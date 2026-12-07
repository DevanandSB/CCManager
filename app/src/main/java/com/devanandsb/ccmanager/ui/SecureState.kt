package com.devanandsb.ccmanager.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import com.devanandsb.ccmanager.security.EncryptedStateStore

/**
 * Like [rememberSaveable], but encrypts the string state with hardware-backed AES-256-GCM + AAD
 * before writing into Android's SavedState Bundle so sensitive form/financial fields are never
 * persisted in plaintext across configuration changes or process death.
 */
@Composable
fun rememberEncryptedSaveable(
    purpose: String,
    vararg inputs: Any?,
    init: () -> String,
): MutableState<String> {
    val context = LocalContext.current
    val inspection = LocalInspectionMode.current
    val saver = Saver<MutableState<String>, String>(
        save = { state ->
            if (inspection) state.value
            else EncryptedStateStore.sealSessionString(context, purpose, state.value)
        },
        restore = { sealed ->
            mutableStateOf(
                if (inspection) sealed
                else EncryptedStateStore.unsealSessionString(context, purpose, sealed),
            )
        },
    )
    return rememberSaveable(inputs = inputs, saver = saver) { mutableStateOf(init()) }
}
