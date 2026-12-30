package com.devanandsb.ccmanager.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.devanandsb.ccmanager.data.Card as CardEntity
import com.devanandsb.ccmanager.data.ImportLog
import com.devanandsb.ccmanager.data.Ledger
import com.devanandsb.ccmanager.data.MailCrypt
import com.devanandsb.ccmanager.data.MailSource
import com.devanandsb.ccmanager.data.Statement
import com.devanandsb.ccmanager.ingest.GmailOAuthBackend
import com.devanandsb.ccmanager.ingest.StatementSync
import com.devanandsb.ccmanager.ingest.SyncState
import com.devanandsb.ccmanager.ingest.SyncWorker
import com.devanandsb.ccmanager.security.Auth
import kotlinx.coroutines.launch

@Composable
fun MailScreen(
    ledger: Ledger,
    log: List<ImportLog>,
    cards: List<CardEntity>,
    statements: List<Statement> = emptyList(),
    needsYou: List<ImportLog>,
    fixKey: String?,
    onFixKeyConsumed: () -> Unit,
    sync: SyncState,
    onSync: () -> Unit,
    onImport: () -> Unit,
    onImported: (StatementSync.Outcome) -> Unit,
    onOpenStatement: (Long) -> Unit,
    onPasswords: () -> Unit,
    onPickGoogleAccount: ((String) -> Unit) -> Unit = {},
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val accounts by ledger.mailSources.collectAsStateWithLifecycle(initialValue = emptyList())
    val connectedAccounts = remember(accounts) { accounts.filter { it.passwordEnc != null && it.user.isNotBlank() } }
    val connected = connectedAccounts.isNotEmpty()
    var showAddAccount by rememberSaveable { mutableStateOf(false) }
    var fixing by remember { mutableStateOf<ImportLog?>(null) }

    LaunchedEffect(fixKey, log) {
        val k = fixKey ?: return@LaunchedEffect
        log.firstOrNull { it.key == k }?.let { fixing = it; onFixKeyConsumed() }
    }

    val cs = MaterialTheme.colorScheme
    Scaffold(
        containerColor = cs.background,
        topBar = {
            if (connected) {
                VaultTopAppBar(
                    title = "Email statements",
                    onBack = onBack,
                )
            } else {
                // Minimal pill back button matching the redesigned Connect Email screen.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = Gutter, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(cs.surfaceContainerLow)
                            .clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = cs.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        },
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Gutter)
                .padding(top = 8.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (connected) {
                StatusCard(connectedAccounts, sync, onSync)
                ConnectedAccountsSection(
                    ledger = ledger,
                    accounts = connectedAccounts,
                    onPasswords = onPasswords,
                    onAddClick = { showAddAccount = !showAddAccount },
                    addOpen = showAddAccount,
                )
            }
            NeedsYouSection(needsYou) { fixing = it }
            if (!connected || showAddAccount) {
                ConnectEmailSection(
                    ledger = ledger,
                    isAdditional = connected,
                    onConnected = {
                        showAddAccount = false
                        onSync()
                    },
                    onCancelAdditional = if (connected) ({ showAddAccount = false }) else null,
                    onPickGoogleAccount = onPickGoogleAccount,
                )
            }
        }
    }

    fixing?.let { e ->
        ImportFixDialog(
            entry = e,
            cards = cards,
            workScope = scope,
            onDismiss = { fixing = null },
            onSkip = { fixing = null; scope.launch { ledger.dismiss(e.key) } },
            onResult = { r -> fixing = null; onImported(r) },
        )
    }
}

@Composable
private fun VaultInputField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(placeholder, color = cs.onSurfaceVariant.copy(alpha = 0.6f)) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = keyboardOptions,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = cs.surfaceContainerHigh,
                unfocusedContainerColor = cs.surfaceContainerHigh,
                focusedBorderColor = cs.primary,
                unfocusedBorderColor = cs.outlineVariant.copy(alpha = 0.5f),
                focusedTextColor = cs.onSurface,
                unfocusedTextColor = cs.onSurface,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun VaultPasswordField(
    state: TextFieldState,
    label: String,
    placeholder: String,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        OutlinedSecureTextField(
            state = state,
            placeholder = { Text(placeholder, color = cs.onSurfaceVariant.copy(alpha = 0.6f)) },
            shape = RoundedCornerShape(12.dp),
            textObfuscationMode = TextObfuscationMode.Hidden,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            trailingIcon = trailingIcon,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = cs.surfaceContainerHigh,
                unfocusedContainerColor = cs.surfaceContainerHigh,
                focusedBorderColor = cs.primary,
                unfocusedBorderColor = cs.outlineVariant.copy(alpha = 0.5f),
                focusedTextColor = cs.onSurface,
                unfocusedTextColor = cs.onSurface,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun StatusCard(
    accounts: List<MailSource>,
    sync: SyncState,
    onSync: () -> Unit,
) {
    val latest = accounts.maxByOrNull { it.lastSyncAt }
    val countLabel = if (accounts.size == 1) "1 account connected" else "${accounts.size} accounts connected"
    val primarySummary = if (accounts.size == 1) accounts.first().user
    else "${accounts.first().user} + ${accounts.size - 1} more"
    VaultCardContainer(
        shape = MaterialTheme.shapes.large,
        contentPadding = PaddingValues(0.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(listOf(Good.copy(alpha = 0.12f), Color.Transparent)))
                .padding(18.dp),
        ) {
            UrgencyBadge(countLabel, UrgencyLevel.Good, showDot = true)
            Spacer(Modifier.height(10.dp))
            Text(
                primarySummary,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.size(6.dp))
            if (sync.running) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(sync.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
                }
            } else {
                val lastSyncAt = latest?.lastSyncAt ?: 0L
                val lastResult = latest?.lastResult.orEmpty()
                Text(
                    (if (lastSyncAt == 0L) "Not synced yet" else "Synced ${android.text.format.DateUtils.getRelativeTimeSpanString(lastSyncAt)}") +
                        (lastResult.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(16.dp))
            VaultPrimaryButton(
                text = "Sync now",
                icon = Icons.Outlined.Sync,
                onClick = onSync,
                enabled = !sync.running,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ConnectEmailSection(
    ledger: Ledger,
    isAdditional: Boolean = false,
    onConnected: () -> Unit,
    onCancelAdditional: (() -> Unit)? = null,
    onPickGoogleAccount: ((String) -> Unit) -> Unit = {},
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var selectedProvider by rememberSaveable { mutableStateOf("google") } // google | yahoo | icloud | other
    var user by rememberEncryptedSaveable("mail_user", isAdditional) { "" }
    val passwordState = rememberTextFieldState()
    var customHost by rememberSaveable { mutableStateOf("") }
    var customPort by rememberSaveable { mutableStateOf("993") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val oauthLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { res ->
        if (res.resultCode != Activity.RESULT_OK) {
            busy = false
            status = "Google sign-in cancelled."
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            try {
                val authResult = GmailOAuthBackend.extractResultFromIntent(context, res.data)
                val token = authResult.accessToken
                if (token.isNullOrBlank()) {
                    status = "Couldn't connect Google Account."
                    busy = false
                    return@launch
                }
                val email = GmailOAuthBackend.fetchEmailAddress(context, token)
                ledger.saveMailAccount(
                    id = 0,
                    user = email,
                    password = GmailOAuthBackend.GMAIL_OAUTH_MARKER,
                    host = GmailOAuthBackend.GMAIL_OAUTH_HOST,
                    port = GmailOAuthBackend.GMAIL_OAUTH_PORT,
                    extraSenders = "",
                    lookbackDays = StatementSync.MAX_FETCH_LOOKBACK_DAYS,
                    profile = null,
                )
                SyncWorker.enable(context)
                status = "Connected."
                onConnected()
            } catch (e: Exception) {
                status = if (GmailOAuthBackend.isAuthFailure(e)) {
                    "Google sign-in failed. Try again."
                } else {
                    "Couldn't connect. Check your internet connection."
                }
            } finally {
                busy = false
            }
        }
    }

    fun launchGoogleAuth(accountEmail: String?) {
        val prefs = com.devanandsb.ccmanager.CardsApp.from(context).prefs
        when {
            prefs.completeDataLockdown -> status = "Blocked by Complete Data Lockdown."
            prefs.offlineOnlyMode -> status = "Blocked by Offline-only mode."
            else -> scope.launch {
                busy = true
                status = "Opening Google sign-in…"
                try {
                    val result = GmailOAuthBackend.authorizeInteractive(context, accountEmail)
                    if (result.hasResolution() && result.pendingIntent != null) {
                        oauthLauncher.launch(
                            IntentSenderRequest.Builder(result.pendingIntent!!.intentSender).build(),
                        )
                    } else {
                        val token = result.accessToken
                        if (token.isNullOrBlank()) {
                            status = "Couldn't connect Google Account."
                            busy = false
                        } else {
                            val email = GmailOAuthBackend.fetchEmailAddress(context, token)
                            ledger.saveMailAccount(
                                id = 0,
                                user = email,
                                password = GmailOAuthBackend.GMAIL_OAUTH_MARKER,
                                host = GmailOAuthBackend.GMAIL_OAUTH_HOST,
                                port = GmailOAuthBackend.GMAIL_OAUTH_PORT,
                                extraSenders = "",
                                lookbackDays = StatementSync.MAX_FETCH_LOOKBACK_DAYS,
                                profile = null,
                            )
                            SyncWorker.enable(context)
                            status = "Connected."
                            busy = false
                            onConnected()
                        }
                    }
                } catch (e: Exception) {
                    status = if (e is SecurityException) {
                        "Blocked by offline or lockdown mode."
                    } else {
                        "Couldn't connect Google Account. Try again."
                    }
                    busy = false
                }
            }
        }
    }

    val startGoogleConnect: () -> Unit = {
        val prefs = com.devanandsb.ccmanager.CardsApp.from(context).prefs
        when {
            prefs.completeDataLockdown -> status = "Blocked by Complete Data Lockdown."
            prefs.offlineOnlyMode -> status = "Blocked by Offline-only mode."
            // When adding an additional Gmail, let the user pick which Google account on device first
            // so Play Services doesn't silently re-return the first account's token.
            isAdditional -> onPickGoogleAccount { picked -> launchGoogleAuth(picked) }
            else -> launchGoogleAuth(null)
        }
    }

    val providerHost = when (selectedProvider) {
        "yahoo" -> "imap.mail.yahoo.com"
        "icloud" -> "imap.mail.me.com"
        else -> customHost.trim()
    }
    val providerPort = customPort.toIntOrNull()?.takeIf { it in 1..65535 } ?: 993
    val canConnectImap = user.contains('@') && passwordState.text.isNotBlank() && providerHost.isNotBlank()

    // Simple Login Header
    Column(
        Modifier.padding(top = if (isAdditional) 6.dp else 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(cs.surfaceContainerLow)
                .border(1.dp, cs.outlineVariant.copy(alpha = 0.4f), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Mail,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (isAdditional) "Add another account" else "Connect email",
                style = MaterialTheme.typography.headlineMedium,
                color = cs.onSurface,
            )
            Text(
                "Sign in to import your card statements.",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
            )
        }
    }

    // 4-way Provider Segmented Control
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(
                "google" to "Google",
                "yahoo" to "Yahoo",
                "icloud" to "iCloud",
                "other" to "Other",
            ).forEach { pair ->
                val id = pair.first
                val label = pair.second
                val selected = selectedProvider == id
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) cs.primary else Color.Transparent)
                        .clickable {
                            selectedProvider = id
                            status = null
                        }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }

    if (selectedProvider == "google") {
        // Google Login Panel
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = cs.surfaceContainerLow,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Google Account",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = cs.onSurface,
                    )
                    Text(
                        "One-tap sign in with Google",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = startGoogleConnect,
                    enabled = !busy,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.primary,
                        contentColor = cs.onPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    GoogleGMark(Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (busy) "Connecting…"
                        else if (isAdditional) "Add another Google account"
                        else "Continue with Google",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
    } else {
        // Yahoo / iCloud / Other Login Panel (2-step max, no Statement Password step)
        val isOther = selectedProvider == "other"
        val hint = when (selectedProvider) {
            "yahoo" -> "Yahoo → Security → App passwords"
            "icloud" -> "iCloud → Account Security → App-Specific Passwords"
            else -> ""
        }
        val helpLabel = when (selectedProvider) {
            "yahoo" -> "Open Yahoo Security"
            "icloud" -> "Open Apple Account"
            else -> ""
        }
        val helpUrl = when (selectedProvider) {
            "yahoo" -> "https://login.yahoo.com/myaccount/security/app-password/"
            "icloud" -> "https://account.apple.com/account/manage"
            else -> null
        }
        val emailLabel = when (selectedProvider) {
            "yahoo" -> "Yahoo email address"
            "icloud" -> "iCloud email address"
            else -> "Email address"
        }
        val emailPlaceholder = when (selectedProvider) {
            "yahoo" -> "you@yahoo.com"
            "icloud" -> "you@icloud.com"
            else -> "you@example.com"
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = cs.surfaceContainerLow,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (!isOther && helpUrl != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        StepDot(1)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Create an app password",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = cs.onSurface,
                            )
                            Text(
                                hint,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                helpLabel,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = cs.primary,
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .clickable {
                                        val lockdown = runCatching {
                                            com.devanandsb.ccmanager.CardsApp.from(context).prefs.completeDataLockdown
                                        }.getOrDefault(false)
                                        if (lockdown) {
                                            android.widget.Toast.makeText(
                                                context,
                                                "Blocked by Complete Data Lockdown.",
                                                android.widget.Toast.LENGTH_SHORT,
                                            ).show()
                                        } else {
                                            try {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, helpUrl.toUri()))
                                            } catch (_: Exception) {}
                                        }
                                    },
                            )
                        }
                    }
                    HorizontalDivider(thickness = 0.8.dp, color = cs.outlineVariant.copy(alpha = 0.3f))
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    if (!isOther) {
                        StepDot(2)
                    }
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "Sign in",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onSurface,
                        )
                        if (isOther) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                VaultInputField(
                                    value = customHost,
                                    onValueChange = { customHost = it.trim() },
                                    label = "Mail server",
                                    placeholder = "imap.example.com",
                                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                                    modifier = Modifier.weight(2f),
                                )
                                VaultInputField(
                                    value = customPort,
                                    onValueChange = { customPort = it.filter(Char::isDigit).take(5) },
                                    label = "Port",
                                    placeholder = "993",
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        VaultInputField(
                            value = user,
                            onValueChange = { user = it.trim() },
                            label = emailLabel,
                            placeholder = emailPlaceholder,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false),
                        )
                        VaultPasswordField(
                            state = passwordState,
                            label = "App password",
                            placeholder = "App-specific password",
                        )
                    }
                }
            }
        }

        Button(
            enabled = !busy && canConnectImap,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = cs.primary,
                contentColor = cs.onPrimary,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            onClick = {
                val prefs = com.devanandsb.ccmanager.CardsApp.from(context).prefs
                if (prefs.completeDataLockdown) {
                    status = "Blocked by Complete Data Lockdown."
                    return@Button
                }
                if (prefs.offlineOnlyMode) {
                    status = "Blocked by Offline-only mode."
                    return@Button
                }
                scope.launch {
                    busy = true
                    status = "Connecting…"
                    val pw = passwordState.text.toString()
                    val r = StatementSync.test(context, providerHost, providerPort, user, pw)
                    if (r.startsWith("Connected")) {
                        ledger.saveMailAccount(0, user, pw, providerHost, providerPort, "", StatementSync.MAX_FETCH_LOOKBACK_DAYS, null)
                        SyncWorker.enable(context)
                        passwordState.clearText()
                        user = ""
                        onConnected()
                    }
                    status = r
                    busy = false
                }
            },
        ) {
            Text(
                if (busy) "Connecting…" else "Connect",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            )
        }
    }

    status?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodyMedium,
            color = if (it.startsWith("Connected")) Good else Danger,
        )
    }

    if (onCancelAdditional != null) {
        TextButton(onClick = onCancelAdditional, modifier = Modifier.fillMaxWidth()) {
            Text("Cancel")
        }
    }
}

@Composable
private fun StepDot(number: Int) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier
            .padding(top = 1.dp)
            .size(24.dp)
            .clip(CircleShape)
            .background(cs.primary),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            number.toString(),
            style = MaterialTheme.typography.labelMedium.tabular,
            color = cs.onPrimary,
        )
    }
}

private fun providerDisplayName(account: MailSource): String = when {
    GmailOAuthBackend.isOAuthHost(account.host) -> "Google Account"
    account.host.equals("imap.mail.yahoo.com", ignoreCase = true) -> "Yahoo"
    account.host.equals("imap.mail.me.com", ignoreCase = true) -> "iCloud"
    else -> account.host.ifBlank { "Email" }
}

@Composable
private fun ConnectedAccountsSection(
    ledger: Ledger,
    accounts: List<MailSource>,
    onPasswords: () -> Unit,
    onAddClick: () -> Unit,
    addOpen: Boolean,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionHeader("Connected accounts (${accounts.size})", Modifier.weight(1f))
        TextButton(onClick = onAddClick) {
            Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(if (addOpen) "Hide" else "Add account")
        }
    }
    Panel(padded = false) {
        accounts.forEachIndexed { index, account ->
            if (index > 0) RowDivider()
            AccountEditorRow(ledger = ledger, account = account, totalAccounts = accounts.size)
        }
    }
    SectionHeader("Passwords")
    Panel(padded = false) {
        ListRow(
            Icons.Outlined.Key,
            "Statement passwords",
            "Name, birth date, PAN & saved PDF passwords",
            iconTint = MaterialTheme.colorScheme.primary,
            chevron = true,
            onClick = onPasswords,
        )
    }
}

@Composable
private fun AccountEditorRow(
    ledger: Ledger,
    account: MailSource,
    totalAccounts: Int,
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val deviceSecure = remember(context) { Auth.deviceSecure(context) }

    var open by remember { mutableStateOf(false) }
    val passwordState = rememberTextFieldState()
    var hasPassword by remember(account.id, account.passwordEnc) { mutableStateOf(account.passwordEnc != null) }
    var changingPassword by remember { mutableStateOf(false) }
    var host by remember(account.id, account.host) { mutableStateOf(account.host) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    fun lockAndWipe() {
        open = false
        passwordState.clearText()
        changingPassword = false
        status = null
        confirmRemove = false
    }

    DisposableEffect(lifecycleOwner, deviceSecure) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && deviceSecure && !Auth.inProgress) {
                lockAndWipe()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            lockAndWipe()
        }
    }

    val isGmailOAuth = GmailOAuthBackend.isOAuthHost(account.host)
    val providerLabel = remember(account.host) { providerDisplayName(account) }
    val reconnectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { res ->
        if (res.resultCode != Activity.RESULT_OK) {
            busy = false
            status = "Reconnect cancelled."
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            try {
                val authRes = GmailOAuthBackend.extractResultFromIntent(context, res.data)
                val tok = authRes.accessToken
                status = if (!tok.isNullOrBlank()) "Reconnected." else "Couldn't reconnect."
            } catch (_: Exception) {
                status = "Reconnect failed. Try again."
            } finally {
                busy = false
            }
        }
    }

    val sub = when {
        open -> providerLabel
        account.lastSyncAt == 0L -> "$providerLabel · not synced yet"
        else -> "$providerLabel · Synced ${android.text.format.DateUtils.getRelativeTimeSpanString(account.lastSyncAt)}"
    }

    ListRow(
        Icons.Outlined.Mail,
        account.user,
        sub,
        iconTint = MaterialTheme.colorScheme.primary,
        onClick = {
            if (open) {
                lockAndWipe()
            } else {
                scope.launch {
                    if (deviceSecure && activity != null) {
                        Auth.withVault(activity, "Unlock settings for ${account.user}") {
                            host = account.host
                            hasPassword = account.passwordEnc != null
                            open = true
                            true
                        }
                    } else {
                        host = account.host
                        hasPassword = account.passwordEnc != null
                        open = true
                    }
                }
            }
        },
        action = {
            Icon(
                if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
    AnimatedVisibility(open) {
        Column(
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isGmailOAuth) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GoogleGMark(Modifier.size(20.dp))
                        Text(
                            "Google Account",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                scope.launch {
                                    busy = true
                                    try {
                                        val authRes = GmailOAuthBackend.authorizeInteractive(context, account.user)
                                        if (authRes.hasResolution() && authRes.pendingIntent != null) {
                                            reconnectLauncher.launch(
                                                IntentSenderRequest.Builder(authRes.pendingIntent!!.intentSender).build(),
                                            )
                                        } else {
                                            status = if (!authRes.accessToken.isNullOrBlank()) "Connected." else "Permission needed."
                                            busy = false
                                        }
                                    } catch (_: Exception) {
                                        status = "Couldn't reconnect."
                                        busy = false
                                    }
                                }
                            },
                        ) { Text("Reconnect") }
                    }
                }
            } else {
                if (hasPassword && !changingPassword) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("App password", style = MaterialTheme.typography.bodyMedium)
                            Text("Saved  ••••••••••••••••", style = MaterialTheme.typography.bodySmall, color = Good)
                        }
                        TextButton(onClick = { changingPassword = true }) { Text("Change") }
                    }
                } else {
                    VaultPasswordField(
                        state = passwordState,
                        label = if (hasPassword) "New app password" else "App password",
                        placeholder = "App-specific password",
                        trailingIcon = if (hasPassword) {
                            { TextButton(onClick = { passwordState.clearText(); changingPassword = false }) { Text("Cancel") } }
                        } else null,
                    )
                }
                VaultInputField(
                    value = host,
                    onValueChange = { host = it.trim() },
                    label = "Mail server",
                    placeholder = "imap.example.com",
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                )
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isGmailOAuth) {
                    Button(enabled = !busy, shape = CircleShape, onClick = {
                        scope.launch {
                            val pw = passwordState.text.toString()
                            ledger.saveMailAccount(
                                id = account.id,
                                user = account.user,
                                password = pw.ifBlank { null },
                                host = host,
                                port = account.port,
                                extraSenders = account.extraSenders,
                                lookbackDays = account.lookbackDays,
                                profile = null,
                            )
                            if (pw.isNotBlank()) hasPassword = true
                            passwordState.clearText(); changingPassword = false; status = "Saved."
                        }
                    }) { Text("Save") }
                }
                OutlinedButton(enabled = !busy, shape = CircleShape, onClick = {
                    val prefs = com.devanandsb.ccmanager.CardsApp.from(context).prefs
                    if (prefs.completeDataLockdown) {
                        status = "Blocked by Complete Data Lockdown."
                        return@OutlinedButton
                    }
                    if (prefs.offlineOnlyMode) {
                        status = "Blocked by Offline-only mode."
                        return@OutlinedButton
                    }
                    scope.launch {
                        busy = true; status = "Connecting…"
                        status = if (isGmailOAuth) {
                            StatementSync.testGmailOAuth(context, account.user)
                        } else {
                            val pw = passwordState.text.toString().ifBlank { MailCrypt.dec(account.passwordEnc).orEmpty() }
                            StatementSync.test(context, host, account.port, account.user, pw)
                        }
                        busy = false
                    }
                }) { Text("Test") }
                TextButton(onClick = { confirmRemove = true }) { Text("Remove", color = Danger) }
            }
        }
    }

    if (confirmRemove) {
        ConfirmDialog(
            title = "Remove ${account.user}?",
            body = if (isGmailOAuth) {
                "Disconnects this Google Account and stops syncing. Your saved statements stay."
            } else {
                "Removes this account and stops syncing. Your saved statements stay."
            },
            confirmLabel = "Remove",
            onDismiss = { confirmRemove = false },
            onConfirm = {
                confirmRemove = false
                scope.launch {
                    if (isGmailOAuth) {
                        GmailOAuthBackend.revokeAccount(context, account.user)
                    }
                    ledger.disconnectMailAccount(account.id)
                    if (totalAccounts <= 1) SyncWorker.disable(context)
                }
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
fun MailScreenPreview() {
    CardsTheme {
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
        val dummyLedger = Ledger(ledgerDaoProxy) { _ -> }

        MailScreen(
            ledger = dummyLedger,
            log = emptyList(),
            cards = emptyList(),
            statements = emptyList(),
            needsYou = emptyList(),
            fixKey = null,
            onFixKeyConsumed = {},
            sync = SyncState(false),
            onSync = {},
            onImport = {},
            onImported = {},
            onOpenStatement = {},
            onPasswords = {},
            onBack = {},
        )
    }
}
