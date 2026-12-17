package com.devanandsb.ccmanager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.devanandsb.ccmanager.data.Prefs

/** Light/dark mode selection with smooth sliding control. Changes apply immediately. */
@Composable
fun AppearanceSection(prefs: Prefs) {
    val modes = listOf("system" to "System", "light" to "Light", "dark" to "Dark")
    Column(Modifier.fillMaxWidth()) {
        Text(
            "APP THEME",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        SegmentedPillBar(
            items = modes.map { it.first },
            selected = Appearance.mode,
            label = { id -> modes.first { it.first == id }.second },
            onSelect = { id -> Appearance.mode = id; prefs.themeMode = id },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
