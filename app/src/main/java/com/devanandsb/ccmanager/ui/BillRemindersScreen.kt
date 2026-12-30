package com.devanandsb.ccmanager.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.devanandsb.ccmanager.domain.CardWithDue
import com.devanandsb.ccmanager.domain.Dates
import com.devanandsb.ccmanager.domain.Money
import com.devanandsb.ccmanager.reminders.Notifications
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun BillRemindersScreen(
    sampleCard: CardWithDue?,
    sampleMinDuePaise: Long? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val isDark = LocalIsDark.current

    val card = sampleCard?.card
    val due = sampleCard?.due
    val issuer = card?.issuer ?: "Sample Bank"
    val nickname = card?.nickname ?: "Demo Card"
    val last4 = card?.last4 ?: "4321"
    val dueDate = due?.dueDate ?: LocalDate.of(2026, 12, 15)
    val daysLeft = due?.daysLeft ?: 2L
    val amountPaise = card?.outstandingPaise?.takeIf { it > 0L } ?: 339_662L
    val minPaise = sampleMinDuePaise?.takeIf { it > 0L }
        ?: sampleCard?.paymentSummary?.minDuePaise?.takeIf { it > 0L }
        ?: com.devanandsb.ccmanager.domain.Billing.estimatedMinimumDuePaise(amountPaise, issuer)

    val totalText = Money.inr(amountPaise, true)
    val minText = Money.inr(minPaise, true)
    val dueLongText = Dates.long(dueDate)
    val badgeText = when {
        daysLeft < 0 -> "${-daysLeft}d overdue"
        daysLeft == 0L -> "Due today"
        else -> "${daysLeft}d left"
    }
    val headlineText = when {
        daysLeft < 0 -> "Bill overdue by ${-daysLeft} day${if (daysLeft == -1L) "" else "s"}"
        daysLeft == 0L -> "Bill due today"
        daysLeft == 1L -> "Bill due tomorrow"
        else -> "Bill due in $daysLeft days"
    }
    val urgent = daysLeft <= 3L

    val statusTime = remember {
        val nowTime = LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))
        "$nowTime · ${Dates.weekday(LocalDate.now())}"
    }

    var markedPaidPreview by remember { mutableStateOf(false) }
    var showInlineReply by remember { mutableStateOf(false) }
    var replyAmount by remember { mutableStateOf("") }
    var previewResultText by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            VaultTopAppBar(
                title = "Bill Reminders",
                onBack = onBack,
                actions = {
                    FilledTonalButton(
                        onClick = {
                            val sent = Notifications.sendTestPreview(context, sampleCard)
                            Toast.makeText(
                                context,
                                if (sent) "Test bill reminder sent to shade" else "Allow notifications in Settings first",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("Send test", style = MaterialTheme.typography.labelLarge)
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
                .padding(top = 14.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // Section 1: Android Notification Shade Preview
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Android notification shade",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = if (isDark) MaterialTheme.colorScheme.surfaceContainerLowest else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            0.75.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.40f else 0.50f),
                            MaterialTheme.shapes.extraLarge,
                        ),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // Android status strip
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                statusTime,
                                style = MaterialTheme.typography.labelMedium.tabular,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Wifi, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                                Icon(Icons.Filled.BatteryFull, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            }
                        }

                        // Expanded Android BigPictureStyle Notification
                        VaultCardContainer(
                            shape = MaterialTheme.shapes.extraLarge,
                            contentPadding = PaddingValues(16.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                // Notification header
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        AppLogoBadge(size = 24.dp)
                                        Text(
                                            "Private Vault · now",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Icon(
                                        Icons.Filled.KeyboardArrowUp,
                                        null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }

                                // Headline + description
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        headlineText,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        "Your $nickname statement is ready for payment.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }

                                // BigPicture Card Face + Pending Amount inside Notification
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.large)
                                        .background(Brush.linearGradient(listOf(Color(0xFF181A20), Color(0xFF111216))))
                                        .border(
                                            0.75.dp,
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                            MaterialTheme.shapes.large,
                                        )
                                        .padding(14.dp),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        // Miniature physical Card Face
                                        Box(
                                            Modifier
                                                .weight(0.95f)
                                                .height(106.dp)
                                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                                                .background(
                                                    Brush.linearGradient(
                                                        listOf(Color(card?.color?.toInt() ?: 0xFF282B33.toInt()), Color(0xFF0E1014)),
                                                    ),
                                                )
                                                .border(0.75.dp, Color.White.copy(alpha = 0.22f), androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                                                .padding(10.dp),
                                        ) {
                                            Column(
                                                Modifier.fillMaxSize(),
                                                verticalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Column {
                                                    Text(
                                                        nickname,
                                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                                        color = Color.White,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        issuer,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color.White.copy(alpha = 0.72f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                Column {
                                                    Text(
                                                        "•••• $last4",
                                                        style = MonoSmall,
                                                        color = Color.White,
                                                    )
                                                    Text(
                                                        card?.network?.uppercase() ?: "VISA",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color.White.copy(alpha = 0.72f),
                                                    )
                                                }
                                            }
                                        }

                                        // Right side: Pending Amount, Due Date, Min Due
                                        Column(
                                            Modifier.weight(1.1f),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            UrgencyBadge(
                                                text = badgeText,
                                                level = if (urgent) UrgencyLevel.Urgent else UrgencyLevel.Good,
                                            )
                                            Column {
                                                Text(
                                                    "PENDING AMOUNT",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color(0xFFB8BAC4),
                                                )
                                                Text(
                                                    totalText,
                                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold).tabular,
                                                    color = Color.White,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            HorizontalDivider(color = Color.White.copy(alpha = 0.14f), thickness = 0.75.dp)
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Column {
                                                    Text("DUE DATE", style = MaterialTheme.typography.labelSmall, color = Color(0xFFB8BAC4))
                                                    Text(Dates.short(dueDate), style = MaterialTheme.typography.labelMedium.tabular, color = Color.White)
                                                }
                                                Column(horizontalAlignment = Alignment.End) {
                                                    Text("MIN DUE", style = MaterialTheme.typography.labelSmall, color = Color(0xFFB8BAC4))
                                                    Text(minText, style = MaterialTheme.typography.labelMedium.tabular, color = Color.White)
                                                }
                                            }
                                        }
                                    }
                                }

                                // WhatsApp / Telegram-style inline reply action preview
                                if (showInlineReply) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = replyAmount,
                                            onValueChange = { replyAmount = it },
                                            placeholder = { Text("Enter paid amount") },
                                            singleLine = true,
                                            shape = CircleShape,
                                            modifier = Modifier.weight(1f),
                                        )
                                        IconButton(
                                            onClick = {
                                                val parsed = Money.parse(replyAmount) ?: 0L
                                                if (parsed > 0L) {
                                                    val eval = com.devanandsb.ccmanager.domain.Billing.evaluatePayment(
                                                        totalBillPaise = amountPaise,
                                                        paidPaise = parsed,
                                                        statementMinDuePaise = minPaise,
                                                        issuer = issuer,
                                                    )
                                                    previewResultText = when {
                                                        eval.isPaid -> "${Money.inr(parsed, true)} recorded · Paid"
                                                        eval.isMinimumDuePaid -> "${Money.inr(parsed, true)} · Minimum Due paid"
                                                        else -> "${Money.inr(parsed, true)} · Pending ${Money.inr(eval.pendingPaise, true)}"
                                                    }
                                                    showInlineReply = false
                                                    markedPaidPreview = true
                                                }
                                            },
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send amount", tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                } else {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (markedPaidPreview) {
                                            Surface(
                                                shape = CircleShape,
                                                color = VaultStatus.goodContainer,
                                                modifier = Modifier.clickable {
                                                    markedPaidPreview = false
                                                    previewResultText = null
                                                    replyAmount = ""
                                                },
                                            ) {
                                                Text(
                                                    previewResultText ?: "Marked paid",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = VaultStatus.onGoodContainer,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                                )
                                            }
                                        } else {
                                            TextButton(
                                                onClick = { showInlineReply = true },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    "Already paid",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        }
                                        TextButton(
                                            onClick = {
                                                Toast.makeText(context, "Snoozes reminder until evening or tomorrow morning", Toast.LENGTH_SHORT).show()
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                "Remind later",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Section 2: Collapsed Notification Preview
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Collapsed view",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                VaultCardContainer(
                    shape = MaterialTheme.shapes.extraLarge,
                    contentPadding = PaddingValues(16.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AppLogoBadge(size = 36.dp)
                        Column(Modifier.weight(1f)) {
                            Text(
                                "$nickname · $totalText",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold).tabular,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "$issuer · Due $dueLongText",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun BillRemindersScreenPreview() {
    CardsTheme {
        BillRemindersScreen(sampleCard = null, onBack = {})
    }
}
