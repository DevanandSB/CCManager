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
        // Carousel Header
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = Gutter, end = Gutter, top = 8.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "YOUR ${cards.size} CARDS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "Swipe →",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
        }

        // Tag Filters
        if (availableTags.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = Gutter, end = Gutter, bottom = 16.dp),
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

        Spacer(Modifier.height(40.dp))

        // BILLS TO PAY Section
        val totalDue = remember(pendingBills) { pendingBills.sumOf { it.card.outstandingPaise } }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = Gutter, end = Gutter, bottom = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("BILLS TO PAY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${Money.inr(totalDue)} total", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
        }

        Panel(
            modifier = Modifier.padding(horizontal = Gutter),
            padded = false
        ) {
            pendingBills.forEachIndexed { index, cw ->
                if (index > 0) RowDivider(inset = false)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpen(cw.card.id) }
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f, fill = false).padding(end = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(cw.card.nickname, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        val days = cw.due.daysLeft
                        val color = if (cw.due.overdue || days <= 2) Danger else if (days <= 5) Amber else MaterialTheme.colorScheme.primary
                        val dueStr = if (cw.due.overdue) "Overdue by ${-days} days" else if (days == 0L) "Due today" else "Due in $days days"
                        Text(
                            "${Money.inr(cw.card.outstandingPaise)} · $dueStr",
                            style = MaterialTheme.typography.bodySmall,
                            color = color
                        )
                    }
                    Surface(
                        onClick = { onMarkPaid(cw) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(15.dp),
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

        Spacer(Modifier.height(24.dp))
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
        Spacer(Modifier.height(24.dp))
    }
}
