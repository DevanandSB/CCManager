package com.devanandsb.ccmanager.autofill

import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.service.autofill.Presentations
import android.view.autofill.AutofillManager
import android.widget.RemoteViews
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.devanandsb.ccmanager.CardsApp
import com.devanandsb.ccmanager.R
import com.devanandsb.ccmanager.data.CardSecret
import com.devanandsb.ccmanager.security.Auth
import com.devanandsb.ccmanager.security.SecurityGuard
import com.devanandsb.ccmanager.security.Vault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Invisible screen behind an autofill suggestion: always asks for fingerprint or PIN, then decrypts
 * just the chosen card and hands the filled values back to the system. Cancelling fills nothing.
 */
class AutofillUnlockActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = CardsApp.from(this)
        SecurityGuard.enforceScreenProtection(this, app.prefs.allowScreenshots)
        if (app.prefs.completeDataLockdown) {
            Toast.makeText(applicationContext, "Autofill blocked by Complete Data Lockdown.", Toast.LENGTH_SHORT).show()
            return finishWith(null)
        }
        // Only allow launches via the system autofill IntentSender (callingPackage == null).
        if (callingPackage != null) {
            return finishWith(null)
        }
        // Runs again after a rotation too: the old instance's flow died with it, and an invisible activity
        // that never finishes would swallow every tap. A prompt still on screen reconnects to this one.
        val cardId = intent.getLongExtra(EXTRA_CARD, 0L)
        @Suppress("DEPRECATION")
        val structure = intent.getParcelableExtra<AssistStructure>(AutofillManager.EXTRA_ASSIST_STRUCTURE)
        if (cardId <= 0L || structure == null) return finishWith(null)

        try {
            SecurityGuard.assertSafeForSecretReveal(this)
        } catch (e: SecurityException) {
            Toast.makeText(applicationContext, e.message ?: "Autofill blocked for security reasons.", Toast.LENGTH_LONG).show()
            return finishWith(null)
        }

        lifecycleScope.launch {
            val dataset = try {
                fill(cardId, structure)
            } catch (e: CancellationException) {
                throw e // destroyed (e.g. rotated): the new instance finishes the job
            } catch (e: Vault.KeyLost) {
                Toast.makeText(applicationContext, e.message, Toast.LENGTH_LONG).show()
                null
            } catch (e: SecurityException) {
                Toast.makeText(applicationContext, e.message ?: "Autofill blocked for security reasons.", Toast.LENGTH_LONG).show()
                null
            } catch (_: Exception) {
                null
            }
            finishWith(dataset)
        }
    }

    private suspend fun fill(cardId: Long, structure: AssistStructure): Dataset? {
        SecurityGuard.assertSafeForSecretReveal(this)
        val db = CardsApp.from(this).db
        val (card, secret) = withContext(Dispatchers.IO) { db.dao().card(cardId) to db.dao().secret(cardId) }
        if (card == null || secret == null) return null
        val secure = Auth.deviceSecure(this)
        val draft = Auth.unlockVault(this, "Fill card details") {
            withContext(Dispatchers.IO) {
                val decrypted = Vault.decryptSensitive(
                    cardId = cardId,
                    s = secret,
                    deviceSecure = secure,
                    allowLegacyMigration = true,
                )
                Vault.upgradeIfNeeded(cardId, secret, decrypted, secure)?.let { upgraded ->
                    db.dao().upsertSecret(
                        CardSecret(
                            cardId = cardId,
                            numberEnc = upgraded.number ?: secret.numberEnc,
                            expiryEnc = upgraded.expiry ?: secret.expiryEnc,
                            cvvEnc = upgraded.cvv ?: secret.cvvEnc,
                            holderEnc = upgraded.holder ?: secret.holderEnc,
                        ),
                    )
                }
                decrypted
            }
        } ?: return null
        return try {
            val view = RemoteViews(packageName, R.layout.autofill_item).apply {
                setTextViewText(R.id.autofill_title, "${card.nickname}  ·  •• ${card.last4}")
                setTextViewText(R.id.autofill_subtitle, card.issuer)
            }
            var any = false
            val fields = CardFields.find(structure)
            val ds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Dataset.Builder(Presentations.Builder().setMenuPresentation(view).build()).also { builder ->
                    fields.forEach { f ->
                        CardFields.value(f, draft)?.let {
                            builder.setField(f.id, Field.Builder().setValue(it).build())
                            any = true
                        }
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                Dataset.Builder(view).also { builder ->
                    fields.forEach { f ->
                        @Suppress("DEPRECATION")
                        CardFields.value(f, draft)?.let { builder.setValue(f.id, it); any = true }
                    }
                }
            }
            if (any) ds.build() else null
        } finally {
            draft.wipe()
        }
    }

    private fun finishWith(dataset: Dataset?) {
        if (dataset != null) setResult(RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset))
        else setResult(RESULT_CANCELED)
        finish()
    }

    companion object {
        const val EXTRA_CARD = "card_id"
        const val ACTION_UNLOCK_CARD = "com.devanandsb.ccmanager.action.AUTOFILL_UNLOCK_CARD"
    }
}
