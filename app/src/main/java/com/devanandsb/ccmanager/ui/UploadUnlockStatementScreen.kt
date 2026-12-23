package com.devanandsb.ccmanager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.devanandsb.ccmanager.data.Card
import com.devanandsb.ccmanager.data.Ledger
import com.devanandsb.ccmanager.ingest.StatementSync
import kotlinx.coroutines.launch

@Composable
fun UploadUnlockStatementScreen(
    pendingKey: String,
    preferredCardId: Long?,
    initialNeedsCardPick: Boolean = false,
    prefillOnly: Boolean = false,
    expectedIssuer: String? = null,
    expectedLast4: String? = null,
    initialError: String? = null,
    ledger: Ledger,
    cards: List<Card>,
    onBack: () -> Unit,
    onAddCard: (() -> Unit)? = null,
    onSubmitUnlock: ((password: String, remember: Boolean) -> Unit)? = null,
    onImported: (StatementSync.Outcome) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loading = LocalStatementLoading.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    val passwordState = rememberTextFieldState()
    var showPassword by remember { mutableStateOf(false) }
    var rememberForCard by rememberSaveable { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var rejected by remember { mutableStateOf(false) }
    var error by remember(initialError) { mutableStateOf(initialError) }
    LaunchedEffect(passwordState.text.toString()) {
        if (!rejected && passwordState.text.isNotEmpty()) error = null
    }

    val submitUnlock: () -> Unit = {
        val pw = passwordState.text.toString().trim()
        if (pw.isNotEmpty()) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            passwordState.clearText()
            if (onSubmitUnlock != null) {
                onSubmitUnlock(pw, rememberForCard)
            } else {
                scope.launch {
                    busy = true
                    error = null
                    loading?.begin(scope, "statement.pdf")
                    var res: StatementSync.Outcome? = null
                    val outcome = try {
                        res = StatementSync.fix(
                            context = context,
                            key = pendingKey,
                            password = pw,
                            cardId = preferredCardId,
                            remember = rememberForCard,
                            prefillOnly = prefillOnly,
                            expectedIssuer = expectedIssuer,
                            expectedLast4 = expectedLast4,
                        )
                        res
                    } finally {
                        loading?.end(scope, success = res?.statementId != null || res?.code == "prefill_ready")
                    }
                    busy = false
                    when {
                        outcome.statementId != null || outcome.code in setOf("prefill_ready", "duplicate", "duplicate_reprocess", "confirm_card_match", "card_not_in_app", "confirm_old_statement") ->
                            onImported(outcome)
                        outcome.code == "locked" -> {
                            error = "Incorrect password. Please try again."
                        }
                        outcome.code in setOf("statement_mismatch", "not_statement_bank_doc", "not_valid_statement") -> {
                            rejected = true
                            error = outcome.message
                        }
                        else -> error = outcome.message
                    }
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            passwordState.clearText()
            onBack()
        },
        title = {
            SecureDialogWindow()
            Text(
                text = if (rejected) "Statement Rejected" else "Enter Statement Password",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (!rejected) {
                    OutlinedSecureTextField(
                        state = passwordState,
                        placeholder = { Text("PDF password") },
                        isError = error != null,
                        textObfuscationMode = if (showPassword) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                            autoCorrectEnabled = false,
                        ),
                        onKeyboardAction = { submitUnlock() },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = null,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                error?.let { msg ->
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                if (!rejected) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { rememberForCard = !rememberForCard }
                            .padding(vertical = 4.dp),
                    ) {
                        Checkbox(
                            checked = rememberForCard,
                            onCheckedChange = { rememberForCard = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = MaterialTheme.colorScheme.primary,
                            )
                        )
                        Text(
                            text = "Save password for this card",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (rejected) {
                TextButton(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        onBack()
                    },
                ) {
                    Text("Close")
                }
            } else {
                TextButton(
                    onClick = submitUnlock,
                    enabled = !busy && passwordState.text.isNotBlank(),
                ) {
                    Text(if (busy) "Unlocking…" else "Import")
                }
            }
        },
        dismissButton = if (rejected) null else {
            {
                TextButton(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        passwordState.clearText()
                        onBack()
                    },
                ) {
                    Text("Cancel")
                }
            }
        }
    )
}
