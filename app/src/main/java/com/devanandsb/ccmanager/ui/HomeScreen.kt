package com.devanandsb.ccmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.AddCard
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.LooksOne
import androidx.compose.material.icons.outlined.LooksTwo
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.devanandsb.ccmanager.CardsApp
import com.devanandsb.ccmanager.data.Card as CardEntity
import com.devanandsb.ccmanager.data.CardKind
import com.devanandsb.ccmanager.data.CardPriority
import com.devanandsb.ccmanager.data.CardTag
import com.devanandsb.ccmanager.data.hasTag
import com.devanandsb.ccmanager.data.tagIdList
import com.devanandsb.ccmanager.data.isCredit
import com.devanandsb.ccmanager.domain.Billing
import com.devanandsb.ccmanager.domain.CardWithDue
import com.devanandsb.ccmanager.domain.Dates
import com.devanandsb.ccmanager.domain.Money
import com.devanandsb.ccmanager.security.DeviceSecurityProfile
import com.devanandsb.ccmanager.security.ProtectionLevel
import kotlinx.coroutines.launch

data class InfoItem(
    val id: String,
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val iconTint: Color,
    val isDismissible: Boolean = true,
    val onClick: (() -> Unit)? = null,
)

val FloatingBarClearance = 28.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    cards: List<CardWithDue>?,
    deviceSecure: Boolean,
    completeDataLockdown: Boolean = false,
    securityProfile: DeviceSecurityProfile = DeviceSecurityProfile.previewDefault(),
    onOpen: (Long) -> Unit,
    onAdd: () -> Unit,
    onAddWith: (String?) -> Unit = { onAdd() },
    onEdit: (Long) -> Unit,
    onSettings: () -> Unit,
    onReorder: suspend (List<Long>) -> Unit = {},
    onAssignCardTag: (CardEntity, Long?) -> Unit = { _, _ -> },
) {
    var sheetFor by remember { mutableStateOf<CardWithDue?>(null) }
    var showRearrangeSheet by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    val haptics = LocalHapticFeedback.current

    val locked = LocalLocked.current
    LaunchedEffect(locked) {
        if (locked) {
            sheetFor = null
            showRearrangeSheet = false
        }
    }

    val context = LocalContext.current
    val isPreview = androidx.compose.ui.platform.LocalInspectionMode.current
    val app = if (isPreview) null else CardsApp.from(context)
    val availableTags by (app?.repo?.ledger?.cardTags ?: kotlinx.coroutines.flow.flowOf(emptyList())).collectAsStateWithLifecycle(initialValue = emptyList())
    var selectedTagId by rememberSaveable { mutableStateOf<Long?>(null) }
    var taggingCard by remember { mutableStateOf<CardEntity?>(null) }
    var payingFor by remember { mutableStateOf<CardWithDue?>(null) }
    var payingLatest by remember { mutableStateOf<com.devanandsb.ccmanager.data.Statement?>(null) }
    LaunchedEffect(payingFor?.card?.id) {
        val cid = payingFor?.card?.id
        payingLatest = if (cid != null) app?.repo?.ledger?.latestStatementForCard(cid) else null
    }
    var showCreateTagSheet by remember { mutableStateOf(false) }
    var editingTag by remember { mutableStateOf<CardTag?>(null) }
    val tagById = remember(availableTags) { availableTags.associateBy { it.id } }
    val tagCounts = remember(cards, availableTags) {
        val counts = HashMap<Long, Int>(availableTags.size)
        val list = cards.orEmpty()
        for (tag in availableTags) {
            counts[tag.id] = list.count { it.card.hasTag(tag.id) }
        }
        counts
    }

    val replaySplash = LocalReplaySplash.current
    val ownerName = LocalOwnerName.current
    val topBarEyebrow = timeOfDayGreeting().uppercase()

    val developerOptionsEnabled = remember {
        android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0
    }
    var permanentlyDisabledIds by remember { mutableStateOf(app?.prefs?.permanentlyDisabledInfoIds ?: emptySet()) }
    var dismissedInfoIds by rememberSaveable { mutableStateOf(setOf<String>()) }
    var showInfoSheet by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(completeDataLockdown) {
        if (completeDataLockdown) {
            val current = app?.prefs?.permanentlyDisabledInfoIds ?: emptySet()
            if ("lockdown" in current) {
                val updated = current - "lockdown"
                app?.prefs?.permanentlyDisabledInfoIds = updated
                permanentlyDisabledIds = updated
            }
        }
    }

    LaunchedEffect(developerOptionsEnabled) {
        if (developerOptionsEnabled) {
            val current = app?.prefs?.permanentlyDisabledInfoIds ?: emptySet()
            if ("dev_options" in current) {
                val updated = current - "dev_options"
                app?.prefs?.permanentlyDisabledInfoIds = updated
                permanentlyDisabledIds = updated
            }
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val allInfoItems = remember(completeDataLockdown, deviceSecure, developerOptionsEnabled, primaryColor, permanentlyDisabledIds) {
        buildList {
            if (completeDataLockdown && "lockdown" !in permanentlyDisabledIds) {
                add(
                    InfoItem(
                        id = "lockdown",
                        icon = Icons.Outlined.Shield,
                        title = "Complete Data Lockdown Active",
                        subtitle = "Both Outbound and Inbound data is completely blocked. Your card is supersafe.",
                        iconTint = primaryColor,
                        onClick = onSettings,
                    ),
                )
            }
            if (developerOptionsEnabled && "dev_options" !in permanentlyDisabledIds) {
                add(
                    InfoItem(
                        id = "dev_options",
                        icon = Icons.Outlined.Build,
                        title = "Developer Options Enabled",
                        subtitle = "Exposes app memory and debug interfaces to unauthorized apps; please turn off for better protection.",
                        iconTint = primaryColor,
                    ),
                )
            }
            if (!deviceSecure && "no_lock" !in permanentlyDisabledIds) {
                add(
                    InfoItem(
                        id = "no_lock",
                        icon = Icons.Outlined.Lock,
                        title = "Phone Screen Lock is Off",
                        subtitle = "Set a PIN, pattern, or biometric lock in phone settings for security.",
                        iconTint = primaryColor,
                    ),
                )
            }
        }
    }
    val activeInfoItems = remember(allInfoItems, dismissedInfoIds) {
        allInfoItems.filter { it.id !in dismissedInfoIds }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            VaultTopAppBar(
                eyebrow = topBarEyebrow,
                title = ownerName,
                navigationContent = {
                    AppLogoBadge(
                        size = 40.dp,
                    )
                },
                actions = {
                    Box {
                        VaultIconButton(
                            icon = Icons.Outlined.Notifications,
                            contentDescription = "Info alerts (${activeInfoItems.size})",
                            onClick = { showInfoSheet = true },
                        )
                        if (activeInfoItems.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 4.dp, end = 4.dp)
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = activeInfoItems.size.toString(),
                                    style = TextStyle(fontFamily = InstrumentSans, fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                        }
                    }
                    if ((cards?.size ?: 0) > 1) {
                        VaultIconButton(
                            icon = Icons.Outlined.SwapVert,
                            contentDescription = "Rearrange cards",
                            onClick = { showRearrangeSheet = true },
                        )
                    }
                    VaultIconButton(
                        icon = Icons.Outlined.Settings,
                        contentDescription = "Settings",
                        onClick = onSettings,
                    )
                    VaultIconButton(
                        icon = Icons.Filled.Add,
                        contentDescription = "Add card",
                        onClick = onAdd,
                        filled = true,
                    )
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            when {
                cards == null -> {}
                cards.isEmpty() -> EmptyVaultStage(
                    ownerName = ownerName,
                    securityProfile = securityProfile,
                    onAddWith = onAddWith,
                )
                cards.size == 1 && (cards.first().card.outstandingPaise == 0L || !cards.first().card.billingSet) -> SingleCardSpotlightStage(
                    cw = cards.first(),
                    securityProfile = securityProfile,
                    availableTags = availableTags,
                    onOpen = onOpen,
                    onAddWith = onAddWith,
                    onCardLongClick = { cw -> sheetFor = cw },
                    onAssignTag = { taggingCard = it },
                )
                else -> {
                    val credit = remember(cards) { cards.filter { it.card.isCredit } }
                    val pendingBills = remember(credit) {
                        credit.filter { it.card.billingSet && it.card.outstandingPaise > 0L }
                            .sortedBy { it.due.dueDate }
                    }

                    // Repo.everyCard already emits cards sorted by sortOrder -> issuer -> nickname -> last4 -> id.
                    val sortedCards = cards
                    val shown = remember(sortedCards, selectedTagId) {
                        selectedTagId?.let { tid -> sortedCards.filter { it.card.hasTag(tid) } } ?: sortedCards
                    }

                    if (pendingBills.isNotEmpty()) {
                        PendingBillsLayout(
                            cards = sortedCards,
                            pendingBills = pendingBills,
                            availableTags = availableTags,
                            selectedTagId = selectedTagId,
                            securityProfile = securityProfile,
                            onSelectTag = { selectedTagId = it },
                            onCreateTag = { showCreateTagSheet = true },
                            onOpen = onOpen,
                            onCardLongClick = { cw -> sheetFor = cw },
                            onAssignTag = { taggingCard = it.card },
                            onMarkPaid = { cw -> payingFor = cw },
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                top = 14.dp,
                                bottom = FloatingBarClearance + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                            ),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            if (credit.isNotEmpty()) {
                                item(key = "wealth_header", contentType = "wealth_header") {
                                    WealthEditorialHeader(credit, onOpen)
                                }
                            }

                            item(key = "tag_filters", contentType = "tag_filters") {
                                Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter).padding(bottom = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "YOUR ${cards.size} CARDS",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            "FILTER BY TAG",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(horizontal = Gutter),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        VaultFilterChip(
                                            label = "All (${cards.size})",
                                            selected = selectedTagId == null,
                                            onClick = { selectedTagId = null },
                                        )
                                        availableTags.forEach { tag ->
                                            val count = tagCounts[tag.id] ?: 0
                                            val iconVector = TagIcons.iconFor(tag.icon)
                                            VaultFilterChip(
                                                label = "${tag.name} ($count)",
                                                selected = selectedTagId == tag.id,
                                                leadingIcon = iconVector,
                                                onClick = {
                                                    selectedTagId = if (selectedTagId == tag.id) null else tag.id
                                                },
                                            )
                                        }
                                        VaultFilterChip(
                                            label = "Create Custom Tag",
                                            selected = false,
                                            leadingIcon = Icons.Filled.Add,
                                            onClick = { showCreateTagSheet = true },
                                        )
                                    }
                                }
                            }

                            items(shown, key = { it.card.id }, contentType = { "card" }) { cw ->
                                val landing = FlipBack.pending?.takeIf { it.cardId == cw.card.id }
                                val mod = Modifier
                                    .fillMaxWidth()
                                    .sharedCard(cw.card.id)
                                    .combinedClickable(
                                        onClickLabel = "Open card",
                                        onLongClickLabel = "Card actions",
                                        onClick = { onOpen(cw.card.id) },
                                        onLongClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            sheetFor = cw
                                        },
                                    )

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = Gutter)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (landing != null) LandingFlip(cw, landing, mod, totalCardsCount = cards?.size ?: 2)
                                    else CardFace(cw, ownShadow = false, modifier = mod, totalCardsCount = cards?.size ?: 2)

                                    val cardTags = remember(cw.card.tagIds, cw.card.tagId, tagById) {
                                        cw.card.tagIdList.mapNotNull { tid -> tagById[tid] }
                                    }
                                    
                                    FlowRow(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        cardTags.forEach { assignedTag ->
                                            val iconVector = TagIcons.iconFor(assignedTag.icon)
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                                border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                                onClick = {
                                                    selectedTagId = if (selectedTagId == assignedTag.id) null else assignedTag.id
                                                }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = iconVector,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(13.dp)
                                                    )
                                                    Text(
                                                        assignedTag.name,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                                                    )
                                                }
                                            }
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = Color.Transparent,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                            onClick = { taggingCard = cw.card }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(Icons.Filled.Add, contentDescription = "Add tag", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                                                Text("Tag", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                    }
                                }
                            }

                            item(key = "security_footer", contentType = "security_footer") {
                                Box(Modifier.padding(horizontal = Gutter, vertical = 4.dp)) {
                                    SecurityProtectionFooter(
                                        profile = securityProfile,
                                        onClick = null,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRearrangeSheet && !locked && cards != null && cards.size > 1) {
        RearrangeCardsSheet(
            cards = cards,
            onReorder = { order ->
                scope.launch { onReorder(order) }
            },
            onDismiss = { showRearrangeSheet = false },
        )
    }

    if (showInfoSheet && !locked) {
        InfoBoxSheet(
            items = allInfoItems,
            dismissedIds = dismissedInfoIds,
            onDismissItem = { id -> dismissedInfoIds = dismissedInfoIds + id },
            onPermanentlyDisableItem = { id ->
                val updated = (app?.prefs?.permanentlyDisabledInfoIds ?: emptySet()) + id
                app?.prefs?.permanentlyDisabledInfoIds = updated
                permanentlyDisabledIds = updated
            },
            onDismiss = { showInfoSheet = false },
        )
    }

    taggingCard?.let { card ->
        val liveCard = remember(cards, card.id) {
            cards?.firstOrNull { it.card.id == card.id }?.card ?: card
        }
        TagCardSheet(
            card = liveCard,
            tags = availableTags,
            onAssignTag = { tagId ->
                scope.launch {
                    app?.repo?.setCardTag(card.id, tagId)
                }
            },
            onManageTags = { showCreateTagSheet = true },
            onEditTag = { tag -> editingTag = tag },
            onDeleteTag = { tag ->
                scope.launch {
                    app?.repo?.ledger?.deleteCardTag(tag.id)
                }
            },
            onDismiss = { taggingCard = null },
        )
    }

    payingFor?.let { cw ->
        val c = cw.card
        val d = cw.due
        val dueDay = d.dueDate.toEpochDay()
        val latest = payingLatest?.takeIf { it.cardId == c.id }
        val latestBillDue = latest?.let { com.devanandsb.ccmanager.data.Repo.effectiveStatementDuePaise(it, c.limitPaise) }
        val minDue = latest?.minDuePaise?.takeIf { it > 0L }
        val effectiveTotal = (latestBillDue?.let { minOf(it, c.outstandingPaise) } ?: c.outstandingPaise).coerceAtLeast(0L)

        MarkPaidSheet(
            dueLabel = if (c.billingSet) Dates.weekday(d.dueDate) else c.nickname,
            total = effectiveTotal,
            minimum = minDue,
            onDismiss = { payingFor = null },
            onConfirm = { paise ->
                payingFor = null
                scope.launch {
                    if (c.billingSet) app?.repo?.markPaid(c.id, dueDay, paise)
                    else app?.repo?.setOutstanding(c.id, (c.outstandingPaise - paise).coerceAtLeast(0L))
                    snackbar.showSnackbar("Payment recorded for ${c.nickname}")
                }
            },
        )
    }

    if (showCreateTagSheet) {
        TagEditorSheet(
            category = null,
            onSave = { name, color, icon ->
                showCreateTagSheet = false
                scope.launch {
                    app?.repo?.ledger?.saveCardTag(CardTag(name = name, color = color, icon = icon))
                }
            },
            onDelete = null,
            onDismiss = { showCreateTagSheet = false },
        )
    }

    editingTag?.let { tag ->
        TagEditorSheet(
            category = tag,
            onSave = { name, color, icon ->
                editingTag = null
                scope.launch {
                    app?.repo?.ledger?.saveCardTag(tag.copy(name = name, color = color, icon = icon))
                }
            },
            onDelete = {
                editingTag = null
                scope.launch {
                    app?.repo?.ledger?.deleteCardTag(tag.id)
                }
            },
            onDismiss = { editingTag = null },
        )
    }

    sheetFor?.takeIf { !locked }?.let { cw ->
        ModalBottomSheet(
            onDismissRequest = { sheetFor = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            SecureDialogWindow()
            Row(Modifier.padding(horizontal = 24.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                BankBadge(cw.card.issuer, size = 44.dp)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(cw.card.nickname, style = MaterialTheme.typography.titleMedium)
                    Text("${cw.card.issuer} · •• ${cw.card.last4}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            Panel(Modifier.padding(horizontal = Gutter), padded = false) {
                ListRow(
                    Icons.AutoMirrored.Outlined.OpenInNew,
                    "Open card",
                    onClick = { sheetFor = null; onOpen(cw.card.id) },
                )
                RowDivider()
                ListRow(
                    Icons.Outlined.Payments,
                    "Pay bill",
                    onClick = { sheetFor = null; payingFor = cw },
                )
                RowDivider()
                ListRow(
                    Icons.Outlined.LocalOffer,
                    "Assign Card Tag",
                    onClick = { sheetFor = null; taggingCard = cw.card },
                )
                RowDivider()
                if (cards != null && cards.size > 1) {
                    val scope = rememberCoroutineScope()
                    val context = LocalContext.current
                    
                    if (cw.card.priority != com.devanandsb.ccmanager.data.CardPriority.PRIMARY) {
                        ListRow(
                            Icons.Outlined.LooksOne,
                            "Mark as Primary",
                            onClick = {
                                sheetFor = null
                                scope.launch { app?.repo?.setPrimaryCard(cw.card.id) }
                            },
                        )
                        RowDivider()
                    }
                    
                    if (cw.card.priority != com.devanandsb.ccmanager.data.CardPriority.SECONDARY) {
                        ListRow(
                            Icons.Outlined.LooksTwo,
                            "Mark as Secondary",
                            onClick = {
                                sheetFor = null
                                scope.launch { app?.repo?.setSecondaryCard(cw.card.id) }
                            },
                        )
                        RowDivider()
                    }
                }
                ListRow(
                    Icons.Outlined.Edit,
                    "Edit details",
                    onClick = { sheetFor = null; onEdit(cw.card.id) },
                )
            }
            Spacer(Modifier.navigationBarsPadding().height(20.dp))
        }
    }
}

@Composable
private fun WealthEditorialHeader(credit: List<CardWithDue>, onOpen: (Long) -> Unit) {
    val used = remember(credit) { credit.sumOf { it.totalUsedPaise } }
    val limit = remember(credit) { credit.sumOf { it.card.limitPaise.coerceAtLeast(0L) } }
    val usedOnLimited = remember(credit) { credit.filter { it.card.limitPaise > 0L }.sumOf { it.totalUsedPaise } }
    val next = remember(credit) {
        val dueCards = credit.filter { it.card.billingSet && !(it.due.lastCyclePaid && it.card.outstandingPaise <= 0L) }
        dueCards.filter { it.card.outstandingPaise > 0L }.minByOrNull { it.due.dueDate }
            ?: dueCards.minByOrNull { it.due.dueDate }
    }
    val frac = if (limit > 0L) (usedOnLimited.toDouble() / limit.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
    val utilPct = if (limit > 0L) ((usedOnLimited * 100L) / limit).toInt() else 0

    if (used <= 0L) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Gutter)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "ALL CLEAR",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "All payments completed",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "All cards settled for this cycle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Gutter, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "TOTAL OUTSTANDING",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    Money.inr(used),
                    style = MaterialTheme.typography.displayMedium.tabular,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                if (next != null) {
                    val level = when {
                        next.due.overdue || next.due.daysLeft <= 2 -> UrgencyLevel.Urgent
                        next.due.daysLeft <= 5 -> UrgencyLevel.Warning
                        else -> UrgencyLevel.Neutral
                    }
                    Box(Modifier.padding(top = 4.dp).clip(CircleShape).clickable { onOpen(next.card.id) }) {
                        UrgencyBadge(
                            text = "Next: ${next.card.nickname} · Due ${Dates.short(next.due.dueDate)}",
                            level = level,
                            showDot = true,
                        )
                    }
                }
            }
            if (limit > 0) {
                Spacer(Modifier.width(12.dp))
                CircularUtilizationGauge(
                    fraction = frac,
                    label = "$utilPct%",
                    size = 64.dp,
                )
            }
        }
    }
}

@Composable
private fun EmptyVaultStage(
    ownerName: String,
    securityProfile: DeviceSecurityProfile,
    onAddWith: (String?) -> Unit,
) {
    val hasCustomName = remember(ownerName) { isCustomOwnerName(ownerName) }
    val greetingName = remember(ownerName, hasCustomName) {
        if (!hasCustomName) DEFAULT_OWNER_NAME else ownerName.trim().substringBefore(' ')
    }
    val headline = if (hasCustomName) {
        "${timeOfDayGreeting()}, $greetingName.\nAdd your first card."
    } else {
        "Welcome, $greetingName.\nAdd your first card."
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = Gutter,
                end = Gutter,
                top = 16.dp,
                bottom = FloatingBarClearance + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BlueprintCardStage(
            badgeText = "STORED ONLY ON YOUR PHONE",
            modifier = Modifier.height(190.dp),
            onClick = { onAddWith("scan") },
        )
        Spacer(Modifier.height(20.dp))
        Text(
            headline,
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Track due dates, statements, and card details privately on your phone.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        Spacer(Modifier.height(22.dp))
        CardLaunchpadDock(onAddWith)
        Spacer(Modifier.height(20.dp))
        SecurityProtectionFooter(
            profile = securityProfile,
            onClick = null,
        )
    }
}

@Composable
private fun SingleCardSpotlightStage(
    cw: CardWithDue,
    securityProfile: DeviceSecurityProfile,
    availableTags: List<CardTag>,
    onOpen: (Long) -> Unit,
    onAddWith: (String?) -> Unit,
    onCardLongClick: (CardWithDue) -> Unit,
    onAssignTag: (CardEntity) -> Unit,
) {
    val c = cw.card
    val tagById = remember(availableTags) { availableTags.associateBy { it.id } }
    val assignedTags = remember(c.tagIds, c.tagId, availableTags) {
        c.tagIdList.mapNotNull { tid -> tagById[tid] }
    }

    val landing = FlipBack.pending?.takeIf { it.cardId == c.id }
    val haptics = LocalHapticFeedback.current
    val cardModifier = Modifier
        .fillMaxWidth()
        .sharedCard(c.id)
        .combinedClickable(
            onClickLabel = "Open card",
            onLongClickLabel = "Card actions",
            onClick = { onOpen(c.id) },
            onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onCardLongClick(cw)
            },
        )

    val currentCycleSpend = c.outstandingPaise
    val availableLimitP = (c.limitPaise - c.outstandingPaise).coerceAtLeast(0L)
    val shownDue = cw.due.dueDate

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = Gutter,
                end = Gutter,
                top = 16.dp,
                bottom = FloatingBarClearance + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
            ),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Hero Card Sleeve Container
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Card Face
                if (landing != null) LandingFlip(cw, landing, cardModifier, totalCardsCount = 1)
                else CardFace(cw, ownShadow = false, modifier = cardModifier, totalCardsCount = 1)

                // Tags Row
                FlowRow(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    assignedTags.forEach { tag ->
                        val iconVector = TagIcons.iconFor(tag.icon)
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = iconVector,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    tag.name,
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                )
                            }
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        onClick = { onAssignTag(c) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Add tag", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                            Text("Tag", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // Current Bill Cycle Summary Container
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            shadowElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Top Row: Bill Cycle Spend + Due Badge
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "CURRENT BILL CYCLE",
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            Money.inr(currentCycleSpend, true),
                            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.40f)),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                Icons.Outlined.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                "Due ${Dates.short(shownDue)}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                // Bottom 2-Column Grid: Available Limit + Credit Limit
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "AVAILABLE LIMIT",
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            if (c.limitPaise > 0L) Money.inr(availableLimitP, true) else "Not set",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "CREDIT LIMIT",
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            if (c.limitPaise > 0L) Money.inr(c.limitPaise, true) else "Not set",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // Subtle Add Second Card Prompt ("Add another card")
        val dashPrimary = MaterialTheme.colorScheme.primary
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.5f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            onClick = { onAddWith("scan") },
            modifier = Modifier
                .fillMaxWidth()
                .drawWithCache {
                    val stroke = Stroke(
                        width = 1.2f.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 10f), 0f),
                    )
                    val cr = CornerRadius(20.dp.toPx())
                    val color = dashPrimary.copy(alpha = 0.35f)
                    onDrawBehind {
                        drawRoundRect(
                            color = color,
                            style = stroke,
                            cornerRadius = cr,
                        )
                    }
                },
        ) {
            Row(
                Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.AddCard,
                        contentDescription = "Add card",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Column(Modifier.weight(1f)) {
                    Text(
                        "Add another card",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "Scan or tap NFC to store a second card.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        SecurityProtectionFooter(
            profile = securityProfile,
            onClick = null,
        )
    }
}

@Composable
internal fun SecurityProtectionFooter(
    profile: DeviceSecurityProfile,
    onClick: (() -> Unit)?,
) {
    val accent = MaterialTheme.colorScheme.primary
    val icon = when (profile.level) {
        ProtectionLevel.HARDWARE_CHIP -> Icons.Outlined.Memory
        ProtectionLevel.HARDWARE_TEE -> Icons.Filled.VerifiedUser
        ProtectionLevel.SOFTWARE -> Icons.Outlined.Shield
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = "Secured",
                tint = accent,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = profile.badgeLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InfoBoxSheet(
    items: List<InfoItem>,
    dismissedIds: Set<String>,
    onDismissItem: (String) -> Unit,
    onPermanentlyDisableItem: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val active = items.filter { it.id !in dismissedIds }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        SecureDialogWindow()
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Info Box & System Alerts",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "Active system alerts and security notifications",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (active.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    active.forEach { item ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        imageVector = item.icon,
                                        contentDescription = null,
                                        tint = item.iconTint,
                                        modifier = Modifier.size(24.dp).padding(top = 2.dp)
                                    )
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            item.title,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            item.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(onClick = { onDismissItem(item.id) }) {
                                        Text("Dismiss", style = MaterialTheme.typography.labelMedium)
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    TextButton(onClick = { onPermanentlyDisableItem(item.id) }) {
                                        Text(
                                            "Permanently disable",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    "No system info alerts.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagCardSheet(
    card: CardEntity,
    tags: List<CardTag>,
    onAssignTag: (Long?) -> Unit,
    onManageTags: () -> Unit,
    onEditTag: (CardTag) -> Unit,
    onDeleteTag: (CardTag) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        SecureDialogWindow()
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Assign Card Tags",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "${card.nickname} •• ${card.last4}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { onDismiss(); onManageTags() }) {
                    Text("Create Custom Tag", style = MaterialTheme.typography.labelMedium)
                }
            }

            val assignedTags = remember(card.tagIds, card.tagId, tags) {
                card.tagIdList.mapNotNull { tid -> tags.firstOrNull { it.id == tid } }
            }

            if (assignedTags.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "CURRENTLY ASSIGNED (${assignedTags.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        assignedTags.forEach { tag ->
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                                onClick = { onAssignTag(tag.id) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = "Assigned",
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Text(
                                        tag.name,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Panel(padded = false) {
                ListRow(
                    icon = Icons.Outlined.RemoveCircleOutline,
                    title = "Clear All Tags",
                    subtitle = if (assignedTags.isNotEmpty()) "Remove all assigned tags" else "No tags assigned",
                    iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = { onAssignTag(null) },
                )
                tags.forEach { tag ->
                    RowDivider(inset = true)
                    val iconVector = TagIcons.iconFor(tag.icon)
                    val isAssigned = card.hasTag(tag.id)
                    ListRow(
                        icon = iconVector,
                        title = tag.name,
                        subtitle = if (isAssigned) "Assigned" else "Tap to assign",
                        iconTint = if (isAssigned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        action = @Composable {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (isAssigned) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = "Assigned",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Add,
                                        contentDescription = "Not assigned",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Spacer(Modifier.width(2.dp))
                                IconButton(
                                    onClick = { onDismiss(); onEditTag(tag) },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Outlined.Edit, "Edit tag", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = { onDeleteTag(tag) },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Outlined.Delete, "Delete tag", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                }
                            }
                        },
                        onClick = { onAssignTag(tag.id) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagEditorSheet(
    category: CardTag?,
    onSave: (String, Long, String) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var tagName by remember { mutableStateOf(category?.name.orEmpty()) }
    var selectedIcon by remember { mutableStateOf(category?.icon ?: "tag") }
    var filterQuery by remember { mutableStateOf("") }
    val primaryColor = MaterialTheme.colorScheme.primary

    val filteredIcons = remember(filterQuery) {
        if (filterQuery.isBlank()) TagIcons.all
        else TagIcons.all.filter { it.label.contains(filterQuery, ignoreCase = true) || it.id.contains(filterQuery, ignoreCase = true) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        SecureDialogWindow()
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (category == null) "Create Custom Tag" else "Edit Tag",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            OutlinedTextField(
                value = tagName,
                onValueChange = { tagName = it },
                label = { Text("Tag Name") },
                placeholder = { Text("e.g. Only for Bank Offers, UPI Cards") },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            // TAG ICON Grid
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "TAG ICON",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        TagIcons.find(selectedIcon).label,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "Search icons",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    placeholder = {
                        Text(
                            "Search icons...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    singleLine = true,
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(minSize = 44.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filteredIcons, key = { it.id }) { iconSpec ->
                        val isSelected = selectedIcon == iconSpec.id
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) primaryColor.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainer)
                                .border(
                                    if (isSelected) 1.5.dp else 0.5.dp,
                                    if (isSelected) primaryColor else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
                                    RoundedCornerShape(12.dp),
                                )
                                .clickable { selectedIcon = iconSpec.id },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = iconSpec.icon,
                                contentDescription = iconSpec.label,
                                tint = if (isSelected) primaryColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            VaultPrimaryButton(
                text = if (category == null) "Create Custom Tag" else "Save Tag",
                enabled = tagName.isNotBlank(),
                onClick = { onSave(tagName.trim(), category?.color ?: 0xFF2563EBL, selectedIcon) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun RearrangeCardsSheet(
    cards: List<CardWithDue>,
    onReorder: (List<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    val cardIdSignature = remember(cards) { cards.map { it.card.id }.toSet() }
    var displayCards by remember(cardIdSignature) {
        mutableStateOf(
            cards.sortedWith(
                compareBy<CardWithDue> { it.card.sortOrder }
                    .thenBy { it.card.issuer.lowercase() }
                    .thenBy { it.card.nickname.lowercase() }
                    .thenBy { it.card.last4 }
                    .thenBy { it.card.id }
            )
        )
    }

    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val haptic = rememberHaptics()

    val dragDropState = rememberDragDropState(
        lazyListState = listState,
        onMove = { fromKey, toKey ->
            val fromId = (fromKey as? String)?.removePrefix("card_")?.toLongOrNull()
            val toId = (toKey as? String)?.removePrefix("card_")?.toLongOrNull()
            if (fromId != null && toId != null && fromId != toId) {
                val idxFrom = displayCards.indexOfFirst { it.card.id == fromId }
                val idxTo = displayCards.indexOfFirst { it.card.id == toId }
                if (idxFrom in displayCards.indices && idxTo in displayCards.indices && idxFrom != idxTo) {
                    val mutable = displayCards.toMutableList()
                    val item = mutable.removeAt(idxFrom)
                    mutable.add(idxTo, item)
                    displayCards = mutable
                    true
                } else {
                    false
                }
            } else {
                false
            }
        },
        onSelect = {
            runCatching { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
        },
        onSwap = {
            runCatching { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        },
        onDragEnd = {
            runCatching { haptic(Haptic.Snap) }
            onReorder(displayCards.map { it.card.id })
        },
    )

    val selectedKey = dragDropState.draggingItemKey
    val holdingKey = dragDropState.holdingItemKey
    val anySelected = selectedKey != null
    val selectedCard = remember(selectedKey, displayCards) {
        val id = (selectedKey as? String)?.removePrefix("card_")?.toLongOrNull()
        if (id != null) displayCards.firstOrNull { it.card.id == id } else null
    }
    val holdingCard = remember(holdingKey, displayCards) {
        val id = (holdingKey as? String)?.removePrefix("card_")?.toLongOrNull()
        if (id != null) displayCards.firstOrNull { it.card.id == id } else null
    }

    val saveAndClose = {
        onReorder(displayCards.map { it.card.id })
        onDismiss()
    }

    Dialog(
        onDismissRequest = saveAndClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        SecureDialogWindow()
        BackHandler(enabled = true) {
            saveAndClose()
        }

        val isDark = LocalIsDark.current
        val primary = MaterialTheme.colorScheme.primary
        val bannerBg by animateColorAsState(
            targetValue = when {
                selectedCard != null -> primary.copy(alpha = if (isDark) 0.16f else 0.10f)
                    .compositeOver(MaterialTheme.colorScheme.surfaceContainer)
                else -> MaterialTheme.colorScheme.surfaceContainerLow
            },
            animationSpec = tween(durationMillis = 180),
            label = "rearrangeBannerBg",
        )
        val bannerBorder by animateColorAsState(
            targetValue = when {
                selectedCard != null -> primary.copy(alpha = 0.50f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.40f)
            },
            animationSpec = tween(durationMillis = 180),
            label = "rearrangeBannerBorder",
        )

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                VaultTopAppBar(
                    eyebrow = "WALLET ORDER",
                    title = "Rearrange Cards",
                    onBack = saveAndClose,
                    backIcon = Icons.Filled.Close,
                    backDescription = "Close",
                    actions = {
                        Button(
                            onClick = saveAndClose,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Done",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            )
                        }
                    },
                )

                // Static status & instruction bar pinned below the top app bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Gutter, vertical = 12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = bannerBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.75.dp, bannerBorder, RoundedCornerShape(14.dp)),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = when {
                                        selectedCard != null -> Icons.Filled.CheckCircle
                                        else -> Icons.Outlined.TouchApp
                                    },
                                    contentDescription = null,
                                    tint = if (selectedCard != null || holdingCard != null) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = when {
                                        selectedCard != null -> "Selected: ${selectedCard.card.nickname} — drag up or down"
                                        holdingCard != null -> "Hold steady for 1 sec to select…"
                                        else -> "Hold any card for 1 sec to select & drag"
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontWeight = if (selectedCard != null) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (selectedCard != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = if (selectedCard != null) primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                                ) {
                                    Text(
                                        text = if (selectedCard != null) "MOVING" else "${displayCards.size} CARDS",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selectedCard != null) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            if (holdingCard != null) {
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(2.5.dp),
                                ) {
                                    drawRect(color = primary.copy(alpha = 0.14f))
                                    val fraction = dragDropState.holdProgress.value.coerceIn(0f, 1f)
                                    if (fraction > 0f) {
                                        drawRect(
                                            color = primary,
                                            size = size.copy(width = size.width * fraction),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Static-framed scrollable & reorderable list
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .dragContainer(
                            dragDropState = dragDropState,
                            enabled = true,
                            holdDurationMillis = 1000L,
                        ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(
                        start = Gutter,
                        end = Gutter,
                        top = 4.dp,
                        bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                    ),
                ) {
                    itemsIndexed(
                        items = displayCards,
                        key = { _, cw -> "card_${cw.card.id}" },
                        contentType = { _, _ -> "rearrange_card" },
                    ) { index, cw ->
                        val itemKey = "card_${cw.card.id}"
                        val isSelected = selectedKey == itemKey
                        val isHolding = holdingKey == itemKey

                        val cardScale by animateFloatAsState(
                            targetValue = when {
                                isSelected -> 1.03f
                                isHolding -> 0.985f
                                anySelected -> 0.98f
                                else -> 1f
                            },
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                            label = "rearrangeScale",
                        )
                        val cardAlpha by animateFloatAsState(
                            targetValue = if (anySelected && !isSelected) 0.56f else 1f,
                            animationSpec = tween(durationMillis = 160),
                            label = "rearrangeAlpha",
                        )
                        val cardElevation by animateDpAsState(
                            targetValue = if (isSelected) 18.dp else 0.dp,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                            label = "rearrangeElevation",
                        )
                        val cardBorderWidth by animateDpAsState(
                            targetValue = when {
                                isSelected -> 2.dp
                                isHolding -> 1.25.dp
                                else -> 0.75.dp
                            },
                            animationSpec = tween(durationMillis = 140),
                            label = "rearrangeBorderWidth",
                        )
                        val cardBorderColor by animateColorAsState(
                            targetValue = when {
                                isSelected -> primary
                                isHolding -> primary.copy(alpha = 0.60f)
                                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.42f else 0.50f)
                            },
                            animationSpec = tween(durationMillis = 140),
                            label = "rearrangeBorderColor",
                        )
                        val cardBg by animateColorAsState(
                            targetValue = when {
                                isSelected -> primary.copy(alpha = if (isDark) 0.16f else 0.09f)
                                    .compositeOver(MaterialTheme.colorScheme.surfaceContainerHigh)
                                isHolding -> MaterialTheme.colorScheme.surfaceContainerHigh
                                isDark -> MaterialTheme.colorScheme.surfaceContainer
                                else -> MaterialTheme.colorScheme.surfaceContainerLowest
                            },
                            animationSpec = tween(durationMillis = 140),
                            label = "rearrangeCardBg",
                        )
                        val cardShape = RoundedCornerShape(18.dp)
                        val accentColor = remember(cw.card.color) { cardBase(cw.card.color) }

                        Surface(
                            shape = cardShape,
                            color = cardBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .zIndex(if (isSelected) 10f else if (isHolding) 2f else 0f)
                                .animateItem(
                                    fadeInSpec = null,
                                    fadeOutSpec = null,
                                    placementSpec = if (isSelected) {
                                        null
                                    } else {
                                        spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMedium,
                                        )
                                    },
                                )
                                .graphicsLayer {
                                    translationY = dragDropState.translationYFor(itemKey)
                                    scaleX = cardScale
                                    scaleY = cardScale
                                    alpha = cardAlpha
                                    shadowElevation = cardElevation.toPx()
                                    shape = cardShape
                                    clip = false
                                }
                                .border(cardBorderWidth, cardBorderColor, cardShape),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                // Rank badge
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) primary
                                            else MaterialTheme.colorScheme.surfaceContainerHighest,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "${index + 1}",
                                        style = MonoSmall.copy(fontWeight = FontWeight.Bold),
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }

                                // Card color swatch strip
                                Box(
                                    modifier = Modifier
                                        .width(4.dp)
                                        .height(34.dp)
                                        .clip(CircleShape)
                                        .background(accentColor),
                                )

                                BankBadge(cw.card.issuer, size = 38.dp)

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = cw.card.nickname,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (isSelected) {
                                            Surface(
                                                shape = CircleShape,
                                                color = primary,
                                            ) {
                                                Text(
                                                    text = "SELECTED",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = "${cw.card.issuer} · •• ${cw.card.last4}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                // Right drag handle + circular 1-sec hold progress ring
                                Box(
                                    modifier = Modifier.size(34.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isHolding) {
                                        Canvas(modifier = Modifier.fillMaxSize()) {
                                            val stroke = 2.5.dp.toPx()
                                            drawArc(
                                                color = primary.copy(alpha = 0.22f),
                                                startAngle = 0f,
                                                sweepAngle = 360f,
                                                useCenter = false,
                                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
                                            )
                                            drawArc(
                                                color = primary,
                                                startAngle = -90f,
                                                sweepAngle = 360f * dragDropState.holdProgress.value.coerceIn(0f, 1f),
                                                useCenter = false,
                                                style = androidx.compose.ui.graphics.drawscope.Stroke(
                                                    width = stroke,
                                                    cap = StrokeCap.Round,
                                                ),
                                            )
                                        }
                                    }
                                    Icon(
                                        imageVector = Icons.Outlined.DragHandle,
                                        contentDescription = "Hold 1 second to drag",
                                        tint = if (isSelected || isHolding) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp),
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

@Preview(showBackground = true)
@Composable
fun HomeScreenPreview() {
    CardsTheme {
        val sampleCard1 = CardEntity(
            id = 1L,
            nickname = "Regalia",
            issuer = "HDFC",
            network = "Visa",
            last4 = "4321",
            limitPaise = 10000000L,
            outstandingPaise = 150000L,
            color = 0xFF1E3A8A,
        )
        val sampleCard2 = CardEntity(
            id = 2L,
            nickname = "SimplyCLICK",
            issuer = "SBI",
            network = "Visa",
            last4 = "8765",
            limitPaise = 5000000L,
            outstandingPaise = 0L,
            color = 0xFF0EA5E9,
        )
        val sampleCards = listOf(
            CardWithDue(
                card = sampleCard1,
                due = Billing.dueInfo(sampleCard1, emptyList()),
            ),
            CardWithDue(
                card = sampleCard2,
                due = Billing.dueInfo(sampleCard2, emptyList()),
            )
        )
        
        HomeScreen(
            cards = sampleCards,
            deviceSecure = true,
            completeDataLockdown = false,
            securityProfile = DeviceSecurityProfile.previewDefault(),
            onOpen = {},
            onAdd = {},
            onAddWith = {},
            onEdit = {},
            onSettings = {},
            onReorder = {},
            onAssignCardTag = { _, _ -> },
        )
    }
}
