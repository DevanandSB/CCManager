package com.devanandsb.ccmanager.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.devanandsb.ccmanager.data.Card
import com.devanandsb.ccmanager.data.Ledger
import com.devanandsb.ccmanager.data.LedgerDao
import com.devanandsb.ccmanager.domain.Issuers
import com.devanandsb.ccmanager.ingest.PdfProfile
import com.devanandsb.ccmanager.ingest.RememberedPdfPassword
import com.devanandsb.ccmanager.ingest.StatementSync
import com.devanandsb.ccmanager.security.Auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PasswordsScreen(
    ledger: Ledger,
    cards: List<Card> = emptyList(),
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val inspection = LocalInspectionMode.current
    val activity = context as? FragmentActivity
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val deviceSecure = remember(context, inspection) { inspection || Auth.deviceSecure(context) }

    var unlocked by remember { mutableStateOf(!deviceSecure || inspection) }
    var loaded by remember { mutableStateOf(inspection) }
    var checkingLock by remember { mutableStateOf(deviceSecure && !inspection) }
    var authError by remember { mutableStateOf<String?>(null) }
    var unlockAttempt by remember { mutableIntStateOf(0) }

    var baseProfile by remember { mutableStateOf(PdfProfile()) }
    var entries by remember {
        mutableStateOf(
            if (inspection) {
                listOf(
                    RememberedPdfPassword("USER0101", cardId = 1L, cardLabel = "HDFC Infinia · •• 1234"),
                    RememberedPdfPassword("user0101", cardId = 2L, cardLabel = "Amazon Pay ICICI · •• 5678"),
                )
            } else {
                emptyList()
            },
        )
    }
    var revealedKeys by remember { mutableStateOf(setOf<String>()) }
    var assignTargetIndex by remember { mutableStateOf<Int?>(null) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var showAddSheet by remember { mutableStateOf(false) }
    var prefillCardIdForAdd by remember { mutableStateOf<Long?>(null) }

    val importLog by remember(ledger, inspection) {
        if (inspection) flowOf(emptyList()) else ledger.importLog
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val lockedMailItems = remember(importLog) {
        importLog.filter { it.outcome == "locked" }
    }

    val activeCards = remember(cards) {
        cards.filter { it.archivedAt == null }.sortedBy { it.nickname.lowercase() }
    }
    val allSelectable = remember(cards) {
        cards.sortedWith(compareBy<Card> { it.archivedAt != null }.thenBy { it.nickname.lowercase() })
    }
    val cardsById = remember(cards) { cards.associateBy { it.id } }

    fun extractEntries(p: PdfProfile): Pair<PdfProfile, List<RememberedPdfPassword>> {
        val patternTemplates = p.templates.filter { it.contains('{') }
        val linkedPws = p.cardPasswords.map { it.password }.toSet()
        val legacyUnlinked = p.templates
            .filter { it.isNotBlank() && !it.contains('{') && it !in linkedPws }
            .distinct()
            .map { RememberedPdfPassword(password = it) }
        val combined = (p.cardPasswords + legacyUnlinked)
            .distinctBy { it.password to it.cardId }
        return p.copy(templates = patternTemplates) to combined
    }

    fun wipeState() {
        baseProfile = PdfProfile()
        entries = emptyList()
        revealedKeys = emptySet()
        assignTargetIndex = null
        editingIndex = null
        showAddSheet = false
        prefillCardIdForAdd = null
        loaded = false
        if (deviceSecure) unlocked = false
    }

    if (!inspection) {
        DisposableEffect(lifecycleOwner, deviceSecure) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP && deviceSecure && !Auth.inProgress && entries.isNotEmpty()) {
                    wipeState()
                    checkingLock = false
                    authError = null
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                wipeState()
            }
        }

        LaunchedEffect(unlockAttempt) {
            if (loaded) return@LaunchedEffect
            if (deviceSecure && activity != null) {
                authError = null
                val source = withContext(Dispatchers.IO) { ledger.profileSourceOnce() }
                if (!ledger.hasSavedProfile(source)) {
                    baseProfile = PdfProfile()
                    entries = emptyList()
                    checkingLock = false
                    unlocked = true
                    loaded = true
                    return@LaunchedEffect
                }

                val isAuthBound = ledger.profileRequiresAuth(source)
                if (!isAuthBound) {
                    val peekResult = withContext(Dispatchers.IO) {
                        runCatching { ledger.profileOrThrow(source) }
                    }
                    if (peekResult.isSuccess) {
                        val (cleanBase, combined) = extractEntries(peekResult.getOrThrow())
                        if (combined.isEmpty()) {
                            baseProfile = cleanBase
                            entries = emptyList()
                            checkingLock = false
                            unlocked = true
                            loaded = true
                            return@LaunchedEffect
                        }
                    }
                }

                // At least one password is saved (or profile is auth-bound / unreadable): always require authentication.
                checkingLock = false
                unlocked = false
                val profileOrNull = Auth.unlockVault(
                    activity = activity,
                    title = "Unlock statement passwords",
                    subtitle = "Verify fingerprint or device lock to view saved PDF passwords.",
                ) {
                    withContext(Dispatchers.IO) {
                        val m = ledger.profileSourceOnce()
                        val p = ledger.profileOrThrow(m)
                        if (ledger.hasSavedProfile(m) && ledger.profileRequiresAuth(m)) {
                            ledger.saveProfile(p, requireAuth = false)
                        }
                        p
                    }
                }
                if (profileOrNull == null) {
                    unlocked = false
                    loaded = false
                    authError = "Verify fingerprint, face, or device PIN to view saved statement passwords."
                    return@LaunchedEffect
                }
                val (cleanBase, combined) = extractEntries(profileOrNull)
                baseProfile = cleanBase
                entries = combined
                unlocked = true
                loaded = true
            } else {
                val p = withContext(Dispatchers.IO) { ledger.profile(ledger.profileSourceOnce()) }
                val (cleanBase, combined) = extractEntries(p)
                baseProfile = cleanBase
                entries = combined
                checkingLock = false
                unlocked = true
                loaded = true
            }
        }
    }

    fun persistEntries(next: List<RememberedPdfPassword>, toastText: String, retryLocked: Boolean = false) = scope.launch {
        if (inspection) {
            entries = next
            return@launch
        }
        val updated = baseProfile.copy(cardPasswords = next)
        val ok = runCatching {
            withContext(Dispatchers.IO) { ledger.saveProfile(updated, requireAuth = false) }
            true
        }.getOrElse {
            if (deviceSecure && activity != null) {
                Auth.withVault(activity, "Confirm updating saved passwords") {
                    withContext(Dispatchers.IO) { ledger.saveProfile(updated, requireAuth = false) }
                    true
                } ?: false
            } else {
                false
            }
        }
        if (ok) {
            entries = next
            val retryResult = if (retryLocked && lockedMailItems.isNotEmpty()) {
                runCatching { StatementSync.retryLockedStatements(context) }.getOrNull()
            } else null
            val finalToast = when {
                retryResult != null && retryResult.unlocked == 1 -> "$toastText · 1 statement unlocked"
                retryResult != null && retryResult.unlocked > 1 -> "$toastText · ${retryResult.unlocked} statements unlocked"
                else -> toastText
            }
            android.widget.Toast.makeText(context, finalToast, android.widget.Toast.LENGTH_SHORT).show()
        } else {
            android.widget.Toast.makeText(context, "Authorization needed to update", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    val cs = MaterialTheme.colorScheme
    val isDark = LocalIsDark.current

    Scaffold(
        containerColor = cs.background,
        topBar = {
            VaultTopAppBar(
                title = "PDF Passwords",
                subtitle = if (!checkingLock && unlocked && loaded) {
                    if (entries.isEmpty()) "Encrypted vault" else "${entries.size} saved in vault"
                } else {
                    null
                },
                onBack = onBack,
            )
        },
        bottomBar = {
            if (!checkingLock && unlocked && loaded) {
                Surface(
                    color = cs.background,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = cs.outlineVariant.copy(alpha = 0.35f),
                        )
                        VaultPrimaryButton(
                            text = if (allSelectable.isEmpty()) "Add a card first" else "Add password",
                            icon = Icons.Filled.Add,
                            enabled = allSelectable.isNotEmpty(),
                            onClick = {
                                prefillCardIdForAdd = null
                                showAddSheet = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Gutter, vertical = 12.dp),
                        )
                    }
                }
            }
        },
    ) { pad ->
        if (checkingLock) {
            Box(Modifier.fillMaxSize().padding(pad))
            return@Scaffold
        }
        if (!unlocked || !loaded) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .padding(horizontal = Gutter),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = cs.surfaceContainerLow,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = if (isDark) 0.45f else 0.55f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .drawBehind {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(cs.primary.copy(alpha = if (isDark) 0.16f else 0.10f), Color.Transparent),
                                        center = Offset(size.width * 0.5f, 0f),
                                        radius = size.width * 0.85f,
                                    ),
                                    center = Offset(size.width * 0.5f, 0f),
                                    radius = size.width * 0.85f,
                                )
                            }
                            .padding(horizontal = 24.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        Box(
                            Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(cs.primary.copy(alpha = if (isDark) 0.18f else 0.12f))
                                .border(1.dp, cs.primary.copy(alpha = 0.35f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = cs.primaryContainer.copy(alpha = if (isDark) 0.6f else 0.85f),
                        ) {
                            Text(
                                "VAULT PROTECTED",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp,
                                ),
                                color = cs.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                "Protected by device security",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = cs.onSurface,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                authError ?: "Verify fingerprint, face, or device lock to view saved statement passwords.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            VaultTonalButton(
                                text = "Back",
                                onClick = onBack,
                                modifier = Modifier.weight(1f),
                            )
                            VaultPrimaryButton(
                                text = "Unlock",
                                onClick = { unlockAttempt++ },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            return@Scaffold
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Gutter)
                .padding(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // App-themed Vault Security Summary Card
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = cs.surfaceContainerLow,
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = if (isDark) 0.45f else 0.55f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(cs.primary.copy(alpha = if (isDark) 0.16f else 0.09f), Color.Transparent),
                                    center = Offset(size.width * 0.9f, 0f),
                                    radius = size.width * 0.7f,
                                ),
                                center = Offset(size.width * 0.9f, 0f),
                                radius = size.width * 0.7f,
                            )
                        }
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(cs.primary.copy(alpha = if (isDark) 0.18f else 0.12f))
                                .border(1.dp, cs.primary.copy(alpha = 0.28f), RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (deviceSecure) Icons.Outlined.VerifiedUser else Icons.Outlined.Shield,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                if (deviceSecure) "Encrypted on this device" else "Device lock is off",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = cs.onSurface,
                            )
                            Text(
                                if (deviceSecure) {
                                    "Only unlocked by your fingerprint, face, or phone PIN."
                                } else {
                                    "Enable a screen lock in Android Settings to protect saved passwords."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = cs.primaryContainer.copy(alpha = if (isDark) 0.6f else 0.85f),
                        ) {
                            Text(
                                if (deviceSecure) "DEVICE PROTECTED" else "LOCK RECOMMENDED",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.6.sp,
                                ),
                                color = cs.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = cs.surfaceContainerHigh,
                        ) {
                            Text(
                                "${entries.size} ${if (entries.size == 1) "PASSWORD" else "PASSWORDS"}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.6.sp,
                                ),
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            // Waiting locked mail statements missing/failing a bank PDF password
            if (lockedMailItems.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (lockedMailItems.size == 1) "1 STATEMENT NEEDS PASSWORD" else "${lockedMailItems.size} STATEMENTS NEED PASSWORD",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                        ),
                        color = cs.primary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        lockedMailItems.forEach { item ->
                            val detectedIssuer = remember(item.sender, item.subject, item.detail) {
                                Issuers.bySender(item.sender)
                                    ?: Issuers.detect("${item.subject} ${item.detail}")?.let { Issuers.byName(it) }
                            }
                            val existingBankEntryIdx = remember(detectedIssuer, entries, cardsById) {
                                if (detectedIssuer == null) -1
                                else entries.indexOfFirst { e ->
                                    val c = e.cardId?.let { cardsById[it] }
                                    c != null && Issuers.sameIssuer(c.issuer, detectedIssuer.name)
                                }
                            }
                            val matchingCard = remember(detectedIssuer, allSelectable) {
                                if (detectedIssuer == null) null
                                else allSelectable.firstOrNull { Issuers.sameIssuer(it.issuer, detectedIssuer.name) }
                            }
                            val hasSavedForBank = existingBankEntryIdx >= 0
                            val subtitleText = when {
                                detectedIssuer != null && !hasSavedForBank -> "No password saved for ${detectedIssuer.name}"
                                detectedIssuer != null && hasSavedForBank -> "Saved ${detectedIssuer.name} password didn't unlock"
                                else -> "Enter its card password to unlock"
                            }
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = cs.primary.copy(alpha = if (isDark) 0.12f else 0.08f),
                                border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.30f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (allSelectable.isNotEmpty()) {
                                            Modifier.clickable {
                                                if (hasSavedForBank) {
                                                    editingIndex = existingBankEntryIdx
                                                } else {
                                                    prefillCardIdForAdd = matchingCard?.id
                                                    showAddSheet = true
                                                }
                                            }
                                        } else Modifier,
                                    ),
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(cs.primary.copy(alpha = if (isDark) 0.22f else 0.14f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Outlined.Lock,
                                            contentDescription = null,
                                            tint = cs.primary,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            item.subject.ifBlank { item.sender.ifBlank { "Locked statement" } },
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            subtitleText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (allSelectable.isNotEmpty()) {
                                        Surface(
                                            shape = CircleShape,
                                            color = cs.primary,
                                        ) {
                                            Text(
                                                if (hasSavedForBank) "Edit" else "Add",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = cs.onPrimary,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Remembered passwords section
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "SAVED PASSWORDS",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                    ),
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                if (entries.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = cs.surfaceContainerLow,
                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = if (isDark) 0.42f else 0.55f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(cs.primary.copy(alpha = if (isDark) 0.16f else 0.10f))
                                    .border(1.dp, cs.primary.copy(alpha = 0.25f), RoundedCornerShape(16.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Outlined.Key,
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            Text(
                                "No saved PDF passwords yet",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = cs.onSurface,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                if (allSelectable.isEmpty()) {
                                    "Add a credit card first. Every statement password must be linked to a card."
                                } else {
                                    "Save a password linked to any card so its statement PDFs unlock automatically."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        entries.forEachIndexed { index, entry ->
                            val card = entry.cardId?.let { cardsById[it] }
                            val key = "${entry.cardId ?: "none"}:${entry.password}:$index"
                            val shown = key in revealedKeys
                            val isUnlinked = card == null && entry.cardLabel.isBlank()
                            val cardTitle = when {
                                card != null -> card.nickname
                                entry.cardLabel.isNotBlank() -> entry.cardLabel
                                else -> "Unlinked PDF password"
                            }
                            val cardMeta = when {
                                card != null -> "${card.issuer} · •• ${card.last4}"
                                entry.cardLabel.isNotBlank() -> "Saved card"
                                allSelectable.isNotEmpty() -> "Tap to link a card"
                                else -> "Needs a card"
                            }

                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = cs.surfaceContainerLow,
                                border = BorderStroke(
                                    1.dp,
                                    if (isUnlinked && allSelectable.isNotEmpty()) {
                                        cs.primary.copy(alpha = 0.4f)
                                    } else {
                                        cs.outlineVariant.copy(alpha = if (isDark) 0.42f else 0.55f)
                                    },
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    // Card identity header
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .then(
                                                if (allSelectable.isNotEmpty()) {
                                                    Modifier.clickable { assignTargetIndex = index }
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        if (card != null) {
                                            BankBadge(card.issuer, size = 40.dp)
                                        } else {
                                            Box(
                                                Modifier
                                                    .size(40.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(cs.primary.copy(alpha = if (isDark) 0.16f else 0.10f)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    Icons.Outlined.Key,
                                                    contentDescription = null,
                                                    tint = cs.primary,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }

                                        Column(
                                            Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                cardTitle,
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                color = cs.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                cardMeta,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (isUnlinked && allSelectable.isNotEmpty()) {
                                                    cs.primary
                                                } else {
                                                    cs.onSurfaceVariant
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }

                                        if (allSelectable.isNotEmpty()) {
                                            Surface(
                                                shape = CircleShape,
                                                color = cs.surfaceContainerHigh,
                                            ) {
                                                Row(
                                                    Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.Link,
                                                        contentDescription = null,
                                                        tint = cs.onSurfaceVariant,
                                                        modifier = Modifier.size(13.dp),
                                                    )
                                                    Text(
                                                        if (card != null) "Change" else "Link",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                        color = cs.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Password vault strip
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (isDark) cs.surfaceContainer else cs.surfaceContainerHighest.copy(alpha = 0.55f))
                                            .border(
                                                0.75.dp,
                                                cs.outlineVariant.copy(alpha = if (isDark) 0.35f else 0.45f),
                                                RoundedCornerShape(14.dp),
                                            )
                                            .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            Icons.Outlined.Lock,
                                            contentDescription = null,
                                            tint = cs.primary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            if (shown) entry.password else "•".repeat(entry.password.length.coerceIn(6, 14)),
                                            style = MonoMedium,
                                            color = if (shown) cs.onSurface else cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        IconButton(
                                            modifier = Modifier.size(38.dp),
                                            onClick = {
                                                revealedKeys = if (shown) revealedKeys - key else revealedKeys + key
                                            },
                                        ) {
                                            Icon(
                                                if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                                contentDescription = if (shown) "Hide password" else "Reveal password",
                                                tint = if (shown) cs.primary else cs.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                        IconButton(
                                            modifier = Modifier.size(38.dp),
                                            onClick = { editingIndex = index },
                                        ) {
                                            Icon(
                                                Icons.Outlined.Edit,
                                                contentDescription = "Edit password",
                                                tint = cs.onSurfaceVariant,
                                                modifier = Modifier.size(19.dp),
                                            )
                                        }
                                        IconButton(
                                            modifier = Modifier.size(38.dp),
                                            onClick = {
                                                val next = entries.toMutableList().apply { removeAt(index) }
                                                revealedKeys -= key
                                                persistEntries(next, "Password removed")
                                            },
                                        ) {
                                            Icon(
                                                Icons.Outlined.DeleteOutline,
                                                contentDescription = "Delete password",
                                                tint = cs.error,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    assignTargetIndex?.let { idx ->
        val current = entries.getOrNull(idx)
        if (current != null) {
            EditSheet(
                title = "Link to card",
                note = "Choose which card's statement PDF this password unlocks.",
                onDismiss = { assignTargetIndex = null },
                confirmLabel = "Done",
                onConfirm = { assignTargetIndex = null },
            ) {
                if (allSelectable.isEmpty()) {
                    Text(
                        "Add a card to your wallet first to link this password.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        allSelectable.forEach { c ->
                            val selected = current.cardId == c.id
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (selected) cs.primaryContainer.copy(alpha = if (isDark) 0.45f else 0.7f) else cs.surfaceContainer,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) cs.primary.copy(alpha = 0.55f) else cs.outlineVariant.copy(alpha = 0.4f),
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        assignTargetIndex = null
                                        val updated = current.copy(
                                            cardId = c.id,
                                            cardLabel = "${c.nickname} · •• ${c.last4}",
                                        )
                                        // One statement password per card: replace any older password previously linked to this card.
                                        val next = listOf(updated) + entries.filterIndexed { i, it ->
                                            i != idx && it.cardId != c.id && !(it.cardId == null && it.password == current.password)
                                        }
                                        persistEntries(next, "Linked to ${c.nickname}", retryLocked = true)
                                    },
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 58.dp)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BankBadge(c.issuer, size = 36.dp)
                                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                        Text(
                                            "${c.nickname} · •• ${c.last4}",
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                            ),
                                            color = cs.onSurface,
                                        )
                                        Text(
                                            c.issuer,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                    if (selected) {
                                        Box(
                                            Modifier
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(cs.primary),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = "Selected",
                                                tint = cs.onPrimary,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingIndex?.let { idx ->
        val current = entries.getOrNull(idx)
        if (current != null) {
            val oldKey = "${current.cardId ?: "none"}:${current.password}:$idx"
            androidx.compose.runtime.key(idx, current.password, current.cardId) {
                var selectedCardId by remember {
                    mutableStateOf(current.cardId?.takeIf { id -> allSelectable.any { it.id == id } } ?: allSelectable.firstOrNull()?.id)
                }
                val passwordState = rememberTextFieldState(initialText = current.password)
                var showEditPw by remember { mutableStateOf(false) }

                EditSheet(
                    title = "Edit statement password",
                    note = "Update the PDF password or linked card. Waiting mail statements are retried automatically.",
                    onDismiss = {
                        passwordState.clearText()
                        editingIndex = null
                    },
                    confirmLabel = "Save changes",
                    confirmEnabled = passwordState.text.isNotBlank() && selectedCardId != null && allSelectable.isNotEmpty(),
                    onConfirm = {
                        val chosen = selectedCardId?.let { cardsById[it] } ?: return@EditSheet
                        val pw = passwordState.text.toString().trim()
                        passwordState.clearText()
                        if (pw.isBlank()) return@EditSheet
                        editingIndex = null
                        val updatedEntry = RememberedPdfPassword(
                            password = pw,
                            cardId = chosen.id,
                            cardLabel = "${chosen.nickname} · •• ${chosen.last4}",
                        )
                        val next = buildList {
                            entries.forEachIndexed { i, it ->
                                if (i == idx) {
                                    add(updatedEntry)
                                } else if (it.cardId != chosen.id && !(it.cardId == null && (it.password == pw || it.password == current.password))) {
                                    add(it)
                                }
                            }
                        }
                        revealedKeys -= oldKey
                        persistEntries(next, "Updated for ${chosen.nickname}", retryLocked = true)
                    },
                ) {
                    if (allSelectable.isNotEmpty()) {
                        Text(
                            "LINKED CARD",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                            ),
                            color = cs.onSurfaceVariant,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            allSelectable.forEach { c ->
                                val sel = c.id == selectedCardId
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (sel) cs.primaryContainer.copy(alpha = if (isDark) 0.45f else 0.7f) else cs.surfaceContainer,
                                    border = BorderStroke(
                                        1.dp,
                                        if (sel) cs.primary.copy(alpha = 0.55f) else cs.outlineVariant.copy(alpha = 0.4f),
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { selectedCardId = c.id },
                                ) {
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 56.dp)
                                            .padding(horizontal = 14.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        BankBadge(c.issuer, size = 34.dp)
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "${c.nickname} · •• ${c.last4}",
                                                style = MaterialTheme.typography.titleSmall.copy(
                                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.SemiBold,
                                                ),
                                                color = cs.onSurface,
                                            )
                                            Text(
                                                c.issuer,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant,
                                            )
                                        }
                                        if (sel) {
                                            Box(
                                                Modifier
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .background(cs.primary),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    Icons.Filled.Check,
                                                    contentDescription = "Selected",
                                                    tint = cs.onPrimary,
                                                    modifier = Modifier.size(15.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    OutlinedSecureTextField(
                        state = passwordState,
                        label = { Text("Statement PDF password") },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = cs.surfaceContainer,
                            focusedContainerColor = cs.surfaceContainer,
                            unfocusedBorderColor = cs.outlineVariant,
                            focusedBorderColor = cs.primary,
                        ),
                        textStyle = MonoMedium,
                        modifier = Modifier.fillMaxWidth(),
                        textObfuscationMode = if (showEditPw) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                        trailingIcon = {
                            IconButton(onClick = { showEditPw = !showEditPw }) {
                                Icon(
                                    if (showEditPw) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showEditPw) "Hide" else "Show",
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    )
                }
            }
        }
    }

    if (showAddSheet) {
        var selectedCardId by remember(allSelectable, prefillCardIdForAdd) {
            mutableStateOf(
                prefillCardIdForAdd?.takeIf { id -> allSelectable.any { it.id == id } }
                    ?: allSelectable.firstOrNull()?.id,
            )
        }
        val passwordState = rememberTextFieldState()
        var showNewPw by remember { mutableStateOf(false) }

        EditSheet(
            title = "Add statement password",
            note = "Link this password to a card so its PDF statements unlock automatically.",
            onDismiss = {
                passwordState.clearText()
                prefillCardIdForAdd = null
                showAddSheet = false
            },
            confirmLabel = "Save password",
            confirmEnabled = passwordState.text.isNotBlank() && selectedCardId != null && allSelectable.isNotEmpty(),
            onConfirm = {
                val chosen = selectedCardId?.let { cardsById[it] } ?: return@EditSheet
                val pw = passwordState.text.toString().trim()
                passwordState.clearText()
                if (pw.isBlank()) return@EditSheet
                prefillCardIdForAdd = null
                showAddSheet = false
                val newEntry = RememberedPdfPassword(
                    password = pw,
                    cardId = chosen.id,
                    cardLabel = "${chosen.nickname} · •• ${chosen.last4}",
                )
                // One statement password per card: replace any older password previously saved for this card.
                val filtered = entries.filterNot { it.cardId == chosen.id || (it.cardId == null && it.password == pw) }
                persistEntries(listOf(newEntry) + filtered, "Saved for ${chosen.nickname}", retryLocked = true)
            },
        ) {
            if (allSelectable.isEmpty()) {
                Text(
                    "Add a card to your wallet first. Every statement password must be linked to a card.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            } else {
                Text(
                    "LINKED CARD",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                    ),
                    color = cs.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    allSelectable.forEach { c ->
                        val sel = c.id == selectedCardId
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (sel) cs.primaryContainer.copy(alpha = if (isDark) 0.45f else 0.7f) else cs.surfaceContainer,
                            border = BorderStroke(
                                1.dp,
                                if (sel) cs.primary.copy(alpha = 0.55f) else cs.outlineVariant.copy(alpha = 0.4f),
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedCardId = c.id },
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BankBadge(c.issuer, size = 34.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${c.nickname} · •• ${c.last4}",
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.SemiBold,
                                        ),
                                        color = cs.onSurface,
                                    )
                                    Text(
                                        c.issuer,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                                if (sel) {
                                    Box(
                                        Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(cs.primary),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = "Selected",
                                            tint = cs.onPrimary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                OutlinedSecureTextField(
                    state = passwordState,
                    label = { Text("Statement PDF password") },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = cs.surfaceContainer,
                        focusedContainerColor = cs.surfaceContainer,
                        unfocusedBorderColor = cs.outlineVariant,
                        focusedBorderColor = cs.primary,
                    ),
                    textStyle = MonoMedium,
                    modifier = Modifier.fillMaxWidth(),
                    textObfuscationMode = if (showNewPw) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                    trailingIcon = {
                        IconButton(onClick = { showNewPw = !showNewPw }) {
                            Icon(
                                if (showNewPw) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showNewPw) "Hide" else "Show",
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun PasswordsScreenPreview() {
    CardsTheme {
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
        val dummyLedger = Ledger(ledgerDaoProxy) { _ -> }

        PasswordsScreen(
            ledger = dummyLedger,
            cards = listOf(
                Card(id = 1L, nickname = "HDFC Infinia", issuer = "HDFC Bank", network = "Visa", last4 = "1234", limitPaise = 50000000L, outstandingPaise = 0L, color = 0xFF004C8F),
                Card(id = 2L, nickname = "Amazon Pay", issuer = "ICICI Bank", network = "Visa", last4 = "5678", limitPaise = 25000000L, outstandingPaise = 0L, color = 0xFFB02A30),
            ),
            onBack = {},
        )
    }
}
