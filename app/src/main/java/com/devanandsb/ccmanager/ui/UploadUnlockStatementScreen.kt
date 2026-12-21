package com.devanandsb.ccmanager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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
    ledger: Ledger,
    cards: List<Card>,
    onBack: () -> Unit,
    onAddCard: (() -> Unit)? = null,
    onImported: (StatementSync.Outcome) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loading = LocalStatementLoading.current

    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var rememberForCard by rememberSaveable { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val submitUnlock: () -> Unit = {
        scope.launch {
            busy = true
            error = null
            loading?.begin(scope, "statement.pdf")
            var res: StatementSync.Outcome? = null
            val outcome = try {
                res = StatementSync.fix(
                    context = context,
                    key = pendingKey,
                    password = password.trim(),
                    cardId = preferredCardId,
                    remember = rememberForCard,
                    applyToBank = rememberForCard,
                    strictPreferredCard = false,
                    prefillOnly = prefillOnly,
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
                else -> error = outcome.message
            }
        }
    }

    AlertDialog(
        onDismissRequest = onBack,
        title = {
            Text(
                text = "Enter Statement Password",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        error = null
                    },
                    placeholder = { Text("PDF password") },
                    singleLine = true,
                    isError = error != null,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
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

                error?.let { msg ->
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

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
                        text = "Remember password for this Card",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = submitUnlock,
                enabled = !busy && password.isNotBlank(),
            ) {
                Text(
                    when {
                        busy -> "Unlocking…"
                        prefillOnly -> "Unlock & Auto-fill"
                        else -> "Unlock & Import"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onBack) {
                Text("Cancel")
            }
        }
    )
}
