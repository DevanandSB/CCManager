package com.devanandsb.ccmanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.devanandsb.ccmanager.domain.Issuers
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DesignSheet(issuer: String, nickname: String, selected: String?, onSelect: (String?) -> Unit, onDismiss: () -> Unit) {
    if (LocalLocked.current) return
    val state = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    fun done() { scope.launch { state.hide() }.invokeOnCompletion { if (!state.isVisible) onDismiss() } }

    val bankColor = remember(issuer) { Issuers.byName(issuer).color }
    val matched = remember(issuer, nickname) { CardArts.match(issuer, nickname) }
    val q = query.trim().lowercase()
    // Full freedom to select any card face across all banks (matching bank faces listed first).
    val allDesigns = remember(issuer, q) {
        val matches: (CardArt) -> Boolean = {
            q.isEmpty() || it.name.lowercase().contains(q) || it.bank.lowercase().contains(q) || it.id.lowercase().contains(q)
        }
        val own = CardArts.forBank(issuer).filter(matches)
        val others = CardArts.all.filter { it.bank != issuer && matches(it) }
        (own + others).distinctBy { it.id }
    }
    val suggested = remember(q, issuer, matched) {
        q.isEmpty() || "auto".contains(q) || "bank colours".contains(q) || issuer.lowercase().contains(q) ||
            (matched != null && matched.name.lowercase().contains(q))
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        SecureDialogWindow()
        SheetTitle("Card design", "Done", ::done)
        SheetSearchField(query, { query = it }, "Search Card Designs")
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.imePadding(),
        ) {
            if (suggested) {
                header("Suggested")
                item(key = "auto", contentType = "tile") {
                    DesignTile("Auto", null, selected == null, matched, bankColor) { onSelect(null) }
                }
                item(key = "bank", contentType = "tile") {
                    DesignTile("Bank colours", null, selected == BANK_COLOURS, null, bankColor) { onSelect(BANK_COLOURS) }
                }
            }
            if (allDesigns.isNotEmpty()) {
                header("All card designs")
                items(allDesigns, key = { it.id }, contentType = { "tile" }) { a ->
                    // No variant names on card faces — pick any design freely.
                    DesignTile(null, null, selected == a.id, a, Issuers.byName(a.bank).color) { onSelect(a.id) }
                }
            }
            if (!suggested && allDesigns.isEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                Text(
                    "No designs match \"${query.trim()}\".", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp),
                )
            }
            item(key = "note", span = { GridItemSpan(maxLineSpan) }, contentType = "note") {
                Text(
                    "Auto picks a matching card look from your bank and card name.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

private fun LazyGridScope.header(text: String) =
    item("h_$text", span = { GridItemSpan(maxLineSpan) }) { SheetSectionLabel(text) }

@Composable
fun DesignSwatch(art: CardArt?, bankColor: Long, modifier: Modifier = Modifier) {
    if (art != null) ArtSurface(art, modifier, blur = false) else Box(modifier.cardBackground(bankColor, 0L))
}

@Composable
private fun DesignTile(title: String?, subtitle: String?, selected: Boolean, art: CardArt?, bankColor: Long, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val ink = if (art != null) (if (art.light) Color(0xFF15171C) else Color.White) else cardInk(bankColor)
    val scrim = if (ink == Color.White) Color.Black.copy(alpha = 0.50f) else Color.White.copy(alpha = 0.65f)
    val primary = MaterialTheme.colorScheme.primary
    Box(
        Modifier.fillMaxWidth().aspectRatio(CARD_RATIO).clip(shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .border(
                if (selected) 2.5.dp else 0.75.dp,
                if (selected) primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
                shape,
            ),
    ) {
        DesignSwatch(art, bankColor, Modifier.matchParentSize())
        if (!title.isNullOrBlank() || !subtitle.isNullOrBlank()) {
            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, scrim)))
                    .padding(start = 10.dp, end = 10.dp, top = 16.dp, bottom = 8.dp),
            ) {
                title?.let {
                    Text(it, color = ink, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                subtitle?.let {
                    Text(it, color = ink.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (selected) Box(
            Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp).clip(CircleShape).background(primary),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp)) }
    }
}
