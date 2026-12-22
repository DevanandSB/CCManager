package com.devanandsb.ccmanager.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast
import com.devanandsb.ccmanager.CardsApp
import java.util.UUID

private const val CLIP_TOKEN_KEY = "com.devanandsb.ccmanager.CLIP_TOKEN"
private const val DEFAULT_CLIPBOARD_CLEAR_MS = 30_000L

/**
 * Copies sensitive text with Android's sensitive-clipboard flag (hides previews and prevents
 * cross-device clipboard sync) and automatically clears it after [clearAfterMs] unless replaced.
 *
 * When Complete Data Lockdown is active, clipboard egress is blocked entirely.
 */
fun copySensitiveText(
    context: Context,
    label: String,
    text: String,
    clearAfterMs: Long = DEFAULT_CLIPBOARD_CLEAR_MS,
    toastMessage: String? = "$label copied!",
) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    val lockdown = runCatching { CardsApp.from(context).prefs.completeDataLockdown }.getOrDefault(false)
    if (lockdown) {
        if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip()
        else cm.setPrimaryClip(ClipData.newPlainText("", ""))
        Toast.makeText(context, "Copy blocked by Complete Data Lockdown", Toast.LENGTH_SHORT).show()
        return
    }
    val token = UUID.randomUUID().toString()
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply {
        putBoolean(
            if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE
            else "android.content.extra.IS_SENSITIVE",
            true,
        )
        putString(CLIP_TOKEN_KEY, token)
    }
    cm.setPrimaryClip(clip)
    if (!toastMessage.isNullOrBlank()) {
        Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
    }
    if (clearAfterMs > 0L) {
        Handler(Looper.getMainLooper()).postDelayed({
            val current = runCatching { cm.primaryClipDescription }.getOrNull()
            val replaced = current != null && current.extras?.getString(CLIP_TOKEN_KEY) != token
            if (!replaced) {
                if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip()
                else cm.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }, clearAfterMs)
    }
}
