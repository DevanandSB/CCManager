package com.devanandsb.ccmanager.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.devanandsb.ccmanager.data.Card as CardEntity
import com.devanandsb.ccmanager.data.ImportLog
import com.devanandsb.ccmanager.data.isCredit
import com.devanandsb.ccmanager.ingest.StatementSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Outcomes the user can fix on the phone: a PDF password, or which card it belongs to. */
val FIXABLE = setOf("locked", "unmatched")

/** "Needs you": one row per email we couldn't finish, each opening its own fix. */
@Composable
fun NeedsYouSection(items: List<ImportLog>, onFix: (ImportLog) -> Unit) {
    if (items.isEmpty()) return
    val themeColor = MaterialTheme.colorScheme.primary
    SectionHeader(if (items.size == 1) "1 statement needs you" else "${items.size} statements need you", color = themeColor)
    Panel(padded = false, color = themeColor.copy(alpha = 0.10f)) {
        items.forEachIndexed { i, e ->
            if (i > 0) RowDivider()
            ListRow(
                if (e.outcome == "locked") Icons.Outlined.Lock else Icons.Outlined.CreditCard,
                e.subject.ifBlank { "(no subject)" },
                if (e.outcome == "locked") "Locked. Enter its password" else "Pick which card it's for",
                iconTint = themeColor, chevron = true, onClick = { onFix(e) },
            )
        }
    }
}

/** Password or card picker for one kept PDF. Retries on the phone; nothing is fetched again. */
@Composable
fun ImportFixDialog(
    entry: ImportLog,
    cards: List<CardEntity>,
    workScope: kotlinx.coroutines.CoroutineScope? = null,
    onDismiss: () -> Unit,
    onSkip: () -> Unit,
    onResult: (StatementSync.Outcome) -> Unit,
) {
    val context = LocalContext.current
    val localScope = rememberCoroutineScope()
    val runScope = workScope ?: localScope
    val loading = LocalStatementLoading.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val locked = entry.outcome == "locked"
    val passwordState = rememberTextFieldState()
    var showPassword by remember { mutableStateOf(false) }
    var rememberPassword by remember { mutableStateOf(true) }
    var cardId by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(passwordState.text.toString()) { error = null }

    val submitFix: () -> Unit = {
        val pw = passwordState.text.toString().takeIf { locked }
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        passwordState.clearText()
        if (workScope != null) {
            onDismiss()
        } else {
            busy = true
        }
        var fixJob: kotlinx.coroutines.Job? = null
        fixJob = runScope.launch {
            loading?.begin(runScope, entry.subject, onCancel = { fixJob?.cancel() })
            var res: StatementSync.Outcome? = null
            val r = try {
                res = StatementSync.fix(context, entry.key, pw, cardId, remember = rememberPassword)
                res
            } catch (_: kotlinx.coroutines.CancellationException) {
                return@launch
            } finally {
                loading?.end(runScope, success = res?.statementId != null)
            }
            if (workScope == null) busy = false
            if (workScope == null && (r.code in setOf("statement_mismatch", "not_statement_bank_doc", "not_valid_statement") || (r.code in FIXABLE && r.code == entry.outcome))) {
                error = r.message
            } else {
                onResult(r)
            }
        }
    }

    EditSheet(
        title = if (locked) "Unlock statement" else "Which card?",
        note = if (locked) null else entry.subject.ifBlank { "(no subject)" },
        onDismiss = {
            if (!busy) {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                passwordState.clearText()
                onDismiss()
            }
        },
        confirmLabel = if (busy) "Trying…" else if (locked) "Import" else "Import",
        confirmEnabled = !busy && (if (locked) passwordState.text.isNotBlank() else cardId != null),
        onConfirm = submitFix,
    ) {
        if (locked) {
            // PDF file summary card matching upload_unlock_statement
            VaultCardContainer(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentPadding = PaddingValues(14.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(VaultStatus.warnContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.PictureAsPdf,
                            null,
                            tint = VaultStatus.onWarnContainer,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            entry.subject.ifBlank { "Protected statement PDF" },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Password-protected PDF",
                            style = MaterialTheme.typography.bodySmall,
                            color = Amber,
                        )
                    }
                }
            }

            OutlinedSecureTextField(
                state = passwordState,
                label = { Text("PDF password") },
                placeholder = { Text("Enter PDF password") },
                shape = MaterialTheme.shapes.small,
                textStyle = MonoMedium,
                textObfuscationMode = if (showPassword) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (showPassword) "Hide password" else "Show password",
                        )
                    }
                },
                isError = error != null,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false,
                ),
                onKeyboardAction = { if (passwordState.text.isNotBlank()) submitFix() },
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                "Usually in the bank's email, e.g. first 4 letters of your name + DDMM of birth.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            VaultCardContainer(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                onClick = { rememberPassword = !rememberPassword },
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Save password for this card", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Reused automatically for future monthly statements of this card.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = rememberPassword, onCheckedChange = { rememberPassword = it })
                }
            }
        } else {
            val creditCards = cards.filter { it.isCredit }
            if (creditCards.isEmpty()) {
                Text(
                    "Add a credit card first, then pick it here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else Panel(padded = false) {
                creditCards.forEachIndexed { i, c ->
                    if (i > 0) RowDivider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { cardId = c.id; error = null }
                            .heightIn(min = 60.dp)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BankBadge(c.issuer, size = 34.dp)
                        Text("${c.nickname} •• ${c.last4}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(start = 14.dp))
                        RadioButton(cardId == c.id, null)
                    }
                }
            }
            if (entry.sender.isNotBlank()) {
                Text(
                    "Statements from this sender will go to this card from now on.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Danger) }
        InlineAction("Skip this statement", onSkip)
    }
}

/** Opens the system file picker for a PDF and runs it through the import pipeline. */
@Composable
fun rememberPdfImporter(onOutcome: (StatementSync.Outcome) -> Unit): () -> Unit {
    val importForCard = rememberPdfImporterForCard { outcome, _ -> onOutcome(outcome) }
    return { importForCard(null) }
}

/** Opens the system file picker for a PDF, remembering an optional target [cardId] and expected identity context. */
@Composable
fun rememberPdfImporterForCard(
    prefillOnly: Boolean = false,
    onOutcome: (StatementSync.Outcome, Long?) -> Unit,
): (Long?) -> Unit {
    val fullImporter = rememberPdfImporterWithExpected(prefillOnly = prefillOnly) { outcome, cid, _, _ ->
        onOutcome(outcome, cid)
    }
    return { cid -> fullImporter(cid, null, null) }
}

/** Opens the system file picker for a PDF with explicit expected bank name and last 4 digits. */
@Composable
fun rememberPdfImporterWithExpected(
    prefillOnly: Boolean = false,
    onOutcome: (StatementSync.Outcome, Long?, String?, String?) -> Unit,
): (Long?, String?, String?) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loading = LocalStatementLoading.current
    var pendingRequest by remember { mutableStateOf<Triple<Long?, String?, String?>?>(null) }
    var activeJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val req = pendingRequest
        pendingRequest = null
        if (uri != null && req != null) {
            activeJob?.cancel()
            val job = scope.launch {
                try {
                    val outcome = importUri(
                        context = context,
                        uri = uri,
                        loadingScope = scope,
                        loadingController = loading,
                        preferredCardId = req.first,
                        prefillOnly = prefillOnly,
                        expectedIssuer = req.second,
                        expectedLast4 = req.third,
                        onCancel = { activeJob?.cancel() },
                    )
                    onOutcome(outcome, req.first, req.second, req.third)
                } catch (_: kotlinx.coroutines.CancellationException) {
                    // Cancelled by user via Back or Cancel button on the loading overlay.
                }
            }
            activeJob = job
        }
    }
    return { cid, expIssuer, expLast4 ->
        pendingRequest = Triple(cid, expIssuer, expLast4)
        launcher.launch(arrayOf("application/pdf"))
    }
}

/**
 * Reads a content URI (picked or shared) once into memory and imports it without prompting for authentication.
 */
suspend fun importUri(
    context: Context,
    uri: Uri,
    loadingScope: kotlinx.coroutines.CoroutineScope? = null,
    loadingController: StatementLoadingController? = null,
    preferredCardId: Long? = null,
    prefillOnly: Boolean = false,
    expectedIssuer: String? = null,
    expectedLast4: String? = null,
    onCancel: (() -> Unit)? = null,
): StatementSync.Outcome {
    val read = withContext(Dispatchers.IO) {
        runCatching {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: "statement.pdf"
            val bytes = context.contentResolver.openInputStream(uri)?.use {
                com.devanandsb.ccmanager.security.SecurityGuard.readBytesBounded(it, 20_000_000, "PDF")
            } ?: error("empty")
            name to bytes
        }.getOrNull()
    } ?: return StatementSync.Outcome("error", "Couldn't read that file (or it exceeds 20 MB).")
    val (fileName, bytes) = read

    var trackingActive = false
    val beginLoading: () -> Unit = {
        if (!trackingActive && loadingController != null && loadingScope != null) {
            trackingActive = true
            loadingController.begin(loadingScope, fileName, onCancel = onCancel)
        }
    }
    val endLoading: (Boolean) -> Unit = { success ->
        if (trackingActive && loadingController != null && loadingScope != null) {
            trackingActive = false
            loadingController.end(loadingScope, success = success)
        }
    }

    beginLoading()
    var success = false
    try {
        val out = StatementSync.importFile(
            context = context,
            fileName = fileName,
            bytes = bytes,
            preferredCardId = preferredCardId,
            prefillOnly = prefillOnly,
            expectedIssuer = expectedIssuer,
            expectedLast4 = expectedLast4,
        )
        success = out.statementId != null || out.code == "prefill_ready"
        return out
    } finally {
        endLoading(success)
    }
}
