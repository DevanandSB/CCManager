package com.devanandsb.ccmanager.ui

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import com.devanandsb.ccmanager.security.DeviceSecurityProfile
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.devanandsb.ccmanager.data.CardTag
import com.devanandsb.ccmanager.data.CardPriority
import com.devanandsb.ccmanager.data.hasTag
import com.devanandsb.ccmanager.data.tagIdList
import com.devanandsb.ccmanager.domain.CardWithDue
import com.devanandsb.ccmanager.domain.Dates
import com.devanandsb.ccmanager.domain.Money

@Composable
fun PendingBillsLayout(
    cards: List<CardWithDue>,
    pendingBills: List<CardWithDue>,
    availableTags: List<CardTag>,
    selectedTagId: Long?,
    securityProfile: DeviceSecurityProfile,
    onSelectTag: (Long?) -> Unit,
    onCreateTag: () -> Unit,
    onOpen: (Long) -> Unit,
    onCardLongClick: (CardWithDue) -> Unit = {},
    onAssignTag: (CardWithDue) -> Unit,
    onMarkPaid: (CardWithDue) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val windowWidthPx = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
    val screenWidthDp = with(density) { windowWidthPx.toDp().value.toInt() }
    val carouselCardWidth = remember(screenWidthDp) { (screenWidthDp - 56).coerceIn(260, 365).dp }
    val shownCards = remember(cards, selectedTagId) {
        val filtered = selectedTagId?.let { tid -> cards.filter { it.card.hasTag(tid) } } ?: cards
        filtered.distinctBy { it.card.id }
    }
    val tagById = remember(availableTags) { availableTags.associateBy { it.id } }
    val tagCounts = remember(cards, availableTags) {
        val map = HashMap<Long, Int>(availableTags.size)
        for (tag in availableTags) {
            map[tag.id] = cards.count { it.card.hasTag(tag.id) }
        }
        map
    }

    Column(Modifier.fillMaxWidth()) {
        // Tag Filters
        if (availableTags.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = Gutter, end = Gutter, bottom = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VaultFilterChip(
                    label = "All (${cards.size})",
                    selected = selectedTagId == null,
                    onClick = { onSelectTag(null) },
                )
                availableTags.forEach { tag ->
                    val count = tagCounts[tag.id] ?: 0
                    VaultFilterChip(
                        label = "${tag.name} ($count)",
                        selected = selectedTagId == tag.id,
                        leadingIcon = TagIcons.iconFor(tag.icon),
                        onClick = { onSelectTag(if (selectedTagId == tag.id) null else tag.id) },
                    )
                }
                VaultFilterChip(
                    label = "Create Custom Tag",
                    selected = false,
                    leadingIcon = Icons.Filled.Add,
                    onClick = onCreateTag,
                )
            }
        }

        // Horizontal Carousel
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = Gutter),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(shownCards, key = { it.card.id }, contentType = { "carousel_card" }) { cw ->
                val cardTags = remember(cw.card.tagIds, cw.card.tagId, tagById) {
                    cw.card.tagIdList.mapNotNull { tid -> tagById[tid] }
                }
                Column(
                    modifier = Modifier.width(carouselCardWidth),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CardFace(
                        cw = cw,
                        ownShadow = true,
                        totalCardsCount = cards.size,
                        modifier = Modifier
                            .fillMaxWidth()
                            .sharedCard(cw.card.id)
                            .combinedClickable(
                                onClickLabel = "Open card",
                                onLongClickLabel = "Card actions",
                                onClick = { onOpen(cw.card.id) },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onCardLongClick(cw)
                                },
                            ),
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        cardTags.forEach { t ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                    .border(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Icon(TagIcons.iconFor(t.icon), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(13.dp))
                                Text(
                                    t.name,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                .border(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), CircleShape)
                                .clickable(onClick = { onAssignTag(cw) })
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "Assign Tag",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = if (cardTags.isEmpty()) "Assign Tag" else "Tag",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(32.dp))

        // BILLS TO PAY Section — spacious individual cards with clean breathing room
        val totalDue = remember(pendingBills) { pendingBills.sumOf { it.card.outstandingPaise } }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = Gutter, end = Gutter, bottom = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "BILLS TO PAY",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.9.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "${Money.inr(totalDue, true)} total",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold).tabular,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Gutter),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            pendingBills.forEach { cw ->
                val days = cw.due.daysLeft
                val paySum = cw.paymentSummary
                val isMinPaid = paySum?.isMinimumDuePaid == true
                val isPartPaid = paySum?.isPartiallyPaid == true
                val accentColor = when {
                    isMinPaid -> Good
                    cw.due.overdue || days <= 2 -> Danger
                    days <= 5 || isPartPaid -> Amber
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val dueStr = when {
                    cw.due.overdue -> "Overdue by ${-days} ${if (days == -1L) "day" else "days"}"
                    days == 0L -> "Due today"
                    days == 1L -> "Due tomorrow"
                    else -> "Due in $days days"
                }
                val statusTag = when {
                    isMinPaid -> "Minimum Due paid"
                    isPartPaid -> "Part paid"
                    else -> null
                }

                VaultCardContainer(
                    shape = RoundedCornerShape(22.dp),
                    contentPadding = PaddingValues(18.dp),
                    onClick = { onOpen(cw.card.id) },
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            BankBadge(cw.card.issuer, size = 40.dp)
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    cw.card.nickname,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${cw.card.issuer} · •• ${cw.card.last4}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (statusTag != null) {
                                Surface(
                                    shape = CircleShape,
                                    color = accentColor.copy(alpha = 0.14f),
                                ) {
                                    Text(
                                        text = statusTag,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = accentColor,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    Money.inr(cw.card.outstandingPaise, true),
                                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold).tabular,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    "$dueStr · ${Dates.short(cw.due.dueDate)}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = accentColor,
                                )
                            }
                            Surface(
                                onClick = { onMarkPaid(cw) },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clip(CircleShape),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "I paid this",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(28.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Gutter, vertical = 4.dp),
        ) {
            SecurityProtectionFooter(
                profile = securityProfile,
                onClick = null,
            )
        }
        Spacer(Modifier.height(28.dp))
    }
}
