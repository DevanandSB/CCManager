package com.devanandsb.ccmanager.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import kotlin.math.roundToInt

/** The few haptics the app uses; each maps to the richest platform constant this phone has. */
enum class Haptic { Tick, Snap, Confirm, Reject }

/**
 * Performs a [Haptic] through the view, so the system's touch-feedback setting is respected.
 * API 30 added CONFIRM / REJECT / GESTURE_END; older phones get the nearest older constant.
 */
@Composable
fun rememberHaptics(): (Haptic) -> Unit {
    val view = LocalView.current
    return remember(view) {
        val perform: (Haptic) -> Unit = { h ->
            val modern = Build.VERSION.SDK_INT >= 30
            view.performHapticFeedback(
                when (h) {
                    Haptic.Tick -> HapticFeedbackConstants.CLOCK_TICK
                    Haptic.Snap -> if (modern) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CLOCK_TICK
                    Haptic.Confirm -> if (modern) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
                    Haptic.Reject -> if (modern) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
                },
            )
        }
        perform
    }
}

/**
 * Plays a beep sound at 70% volume and triggers a mildly strong vibration simultaneously upon card scan / NFC tap success.
 * Temporarily overrides the media volume and system vibration settings (using ALARM attributes) so it vibrates even if touch vibration is disabled.
 */
fun playScanSuccessFeedback(context: Context) {
    val appContext = context.applicationContext

    // 1. Play Tone Beep at 70% volume (overriding media volume)
    val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    if (audioManager != null) {
        try {
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val targetVol = (maxVol * 0.70f).roundToInt().coerceAtLeast(1)
            val prevVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)

            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)

            val toneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 100)
            toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 180)

            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    toneGen.release()
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, prevVol, 0)
                } catch (_: Throwable) {}
            }, 350L)
        } catch (_: Throwable) {
            try {
                val toneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
                toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 180)
                Handler(Looper.getMainLooper()).postDelayed({
                    try { toneGen.release() } catch (_: Throwable) {}
                }, 350L)
            } catch (_: Throwable) {}
        }
    }

    // 2. Synchronized Mildly Strong Vibration (using USAGE_ALARM to bypass system touch vibration off setting)
    val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    vibrator?.let { v ->
        if (v.hasVibrator()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val vibrationAttributes = android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_ALARM)
                v.vibrate(VibrationEffect.createOneShot(180L, 200), vibrationAttributes)
            } else {
                val audioAttributes = AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build()
                @Suppress("DEPRECATION")
                v.vibrate(VibrationEffect.createOneShot(180L, 200), audioAttributes)
            }
        }
    }
}
