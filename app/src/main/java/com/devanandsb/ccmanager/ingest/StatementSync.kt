package com.devanandsb.ccmanager.ingest

import android.content.Context
import com.devanandsb.ccmanager.CardsApp
import com.devanandsb.ccmanager.data.Card
import com.devanandsb.ccmanager.data.ImportLog
import com.devanandsb.ccmanager.data.Ledger
import com.devanandsb.ccmanager.data.LocalLayoutHintStore
import com.devanandsb.ccmanager.data.MailCrypt
import com.devanandsb.ccmanager.data.Statement
import com.devanandsb.ccmanager.data.isCredit
import com.devanandsb.ccmanager.capture.CardText
import com.devanandsb.ccmanager.domain.CardNumbers
import com.devanandsb.ccmanager.domain.Dates
import com.devanandsb.ccmanager.domain.Issuers
import com.devanandsb.ccmanager.domain.StatementDocumentClassifier
import com.devanandsb.ccmanager.domain.StatementDocumentType
import com.devanandsb.ccmanager.reminders.Notifications
import com.devanandsb.ccmanager.reminders.Reminders
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Date

data class SyncState(val running: Boolean = false, val message: String = "")

/**
 * Mail -> PDF -> text -> parsed statement -> encrypted DB. Shared by the daily worker and the
 * manual "Sync now" button; a mutex keeps them from overlapping.
 */
object StatementSync {
    /** Never fetch email statements older than 50 days (enforced even for existing saved accounts). */
    const val MAX_FETCH_LOOKBACK_DAYS = 50

    private val mutex = Mutex()
    private val _state = MutableStateFlow(SyncState())
    val state: StateFlow<SyncState> = _state

    suspend fun run(context: Context): String = runDetailed(context).message

    /** [retryable]: the run failed on the network or mail server, so trying again later may work. */
    class RunResult(val message: String, val retryable: Boolean)

    suspend fun runDetailed(context: Context): RunResult = mutex.withLock {
        _state.value = SyncState(true, "Connecting…")
        try {
            val runOut = try {
                val res = withContext(Dispatchers.IO) { doRun(context) }
                RunResult(res.summary, res.retryable)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (MailSyncBackend.isAuthFailure(e)) {
                    RunResult("Sign-in failed. Check the email and app password.", false)
                } else {
                    RunResult(
                        "Sync failed. Check your connection and try again.",
                        MailSyncBackend.isNetworkFailure(e),
                    )
                }
            }
            withContext(NonCancellable) {
                runCatching { CardsApp.from(context).repo.ledger.recordSync(runOut.message) }
            }
            _state.value = SyncState(false, runOut.message)
            runOut
        } finally {
            // Cancelled or failed while recording: never leave the UI stuck on "Connecting…".
            if (_state.value.running) _state.value = SyncState(false, "Sync stopped.")
        }
    }

    /** Connects and reports which folder would be searched. */
    suspend fun test(context: Context, host: String, port: Int, user: String, password: String): String = withContext(Dispatchers.IO) {
        if (!MailSyncBackend.isAvailable) {
            return@withContext "Email sync is disabled in the Offline build."
        }
        try {
            "Connected. Searching “${MailSyncBackend.test(context, host, port, user, password.replace(" ", ""))}”."
        } catch (_: SecurityException) {
            "Connection blocked by security or offline settings."
        } catch (e: Exception) {
            if (MailSyncBackend.isAuthFailure(e)) {
                "Sign-in failed. Check your email and app password."
            } else {
                "Couldn't connect. Check your email, server, app password, and internet connection."
            }
        }
    }

    /** Verifies an active read-only Gmail OAuth connection. */
    suspend fun testGmailOAuth(context: Context, user: String): String = withContext(Dispatchers.IO) {
        try {
            "Connected. Searching “${GmailOAuthBackend.test(context, user)}”."
        } catch (_: SecurityException) {
            "Connection blocked by security or offline settings."
        } catch (e: Exception) {
            if (GmailOAuthBackend.isAuthFailure(e)) {
                "Permission needed. Tap Reconnect."
            } else {
                "Couldn't connect. Check your internet connection."
            }
        }
    }

    private data class SyncSummary(
        val summary: String,
        val retryable: Boolean = false,
        val authFailures: Int = 0,
    )

    private suspend fun doRun(context: Context): SyncSummary {
        if (!MailSyncBackend.isAvailable) {
            return SyncSummary("Offline build — email sync is compiled out.")
        }
        val app = CardsApp.from(context)
        if (app.prefs.completeDataLockdown) {
            return SyncSummary("Complete Data Lockdown is active.")
        }
        if (app.prefs.offlineOnlyMode) {
            return SyncSummary("Offline-only mode is on.")
        }
        val ledger = app.repo.ledger
        ledger.ensureSeeded()
        val accounts = ledger.connectedMailSourcesOnce()
        if (accounts.isEmpty()) return SyncSummary("Email sync isn't set up.")

        val walletCards = app.repo.activeCards().filter { it.isCredit }
        if (walletCards.isEmpty()) return SyncSummary("Add a credit card to your wallet first.")

        val issuers = walletCards.map { Issuers.byName(it.issuer) }.distinct()
        val learned = ledger.statementSenders()

        Pdf.init(context)
        val profileSrc = ledger.profileSourceOnce()
        val profile = ledger.profile(profileSrc)

        var imported = 0
        var review = 0
        var locked = 0
        var skippedNotInWallet = 0
        var problems = 0
        var foundTotal = 0
        var authFailures = 0
        var retryableFailures = 0
        val batchLatestByCard = HashMap<Long, Pair<Card, Statement>>()

        accounts.forEachIndexed { index, src ->
            val isGmailOAuth = GmailOAuthBackend.isOAuthHost(src.host)
            val password = if (isGmailOAuth) null else MailCrypt.dec(src.passwordEnc)
            if (src.user.isBlank() || (!isGmailOAuth && password == null)) {
                ledger.recordSync(
                    src.id,
                    if (isGmailOAuth) "Gmail address missing. Reconnect Gmail." else "Email or app password missing.",
                )
                authFailures++
                return@forEachIndexed
            }
            val extra = src.extraSenders.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            val matchingLearned = learned.filter { s -> issuers.any { iss -> iss.senders.any { s.contains(it) } } || s in extra }
            val exact = (issuers.flatMap { it.statementFrom } + matchingLearned + extra.filter { it.contains('@') }).distinct()
            val domains = (issuers.flatMap { it.senders } + extra.filterNot { it.contains('@') }).distinct()
            if (exact.isEmpty() && domains.isEmpty()) {
                ledger.recordSync(src.id, "No known statement senders for wallet cards.")
                return@forEachIndexed
            }

            val lookbackDays = src.lookbackDays.coerceIn(1, MAX_FETCH_LOOKBACK_DAYS)
            val since = Date(System.currentTimeMillis() - lookbackDays * 86_400_000L)
            val prefix = if (accounts.size > 1) "${src.user} (${index + 1}/${accounts.size}): " else ""
            _state.value = SyncState(true, "${prefix}Searching mail…")

            var acctImported = 0
            var acctReview = 0
            var acctLocked = 0
            var acctSkipped = 0
            var acctProblems = 0

            val handleEach: suspend (Int, Int, MailPdf, String?) -> Unit = handleEach@{ i, total, mail, failure ->
                if (mail.receivedAt < since.time) return@handleEach
                _state.value = SyncState(true, "${prefix}Reading statement ${i + 1} of $total…")
                val res = if (failure != null) {
                    logError(ledger, mail, failure) to null
                } else {
                    processSafelyWithStatement(context, ledger, walletCards, profile, mail)
                }
                res.second?.let { (card, stmt) ->
                    val prev = batchLatestByCard[card.id]?.second
                    if (prev == null || stmt.statementEpochDay >= prev.statementEpochDay) {
                        batchLatestByCard[card.id] = card to stmt
                    }
                }
                when (res.first) {
                    "imported" -> acctImported++
                    "needs_review" -> acctReview++
                    "locked" -> acctLocked++
                    "not_in_wallet", "card_not_in_app" -> acctSkipped++
                    "duplicate" -> {}
                    else -> acctProblems++
                }
            }

            try {
                val found = if (isGmailOAuth) {
                    GmailOAuthBackend.fetchStatements(
                        context = context,
                        user = src.user,
                        since = since,
                        exact = exact,
                        domains = domains,
                        skip = { key -> ledger.alreadySeen(key) },
                        each = handleEach,
                    )
                } else {
                    MailSyncBackend.fetchStatements(
                        context = context,
                        host = src.host,
                        port = src.port,
                        user = src.user,
                        password = password!!,
                        since = since,
                        exact = exact,
                        domains = domains,
                        skip = { key -> ledger.alreadySeen(key) },
                        each = handleEach,
                    )
                }
                foundTotal += found
                imported += acctImported
                review += acctReview
                locked += acctLocked
                skippedNotInWallet += acctSkipped
                problems += acctProblems
                val acctMsg = formatBatchSummary(found, acctImported, acctReview, acctLocked, acctSkipped, acctProblems)
                ledger.recordSync(src.id, acctMsg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isGmailOAuth && GmailOAuthBackend.isAuthFailure(e)) {
                    authFailures++
                    ledger.recordSync(src.id, "Gmail permission expired. Tap Reconnect Gmail.")
                } else if (MailSyncBackend.isAuthFailure(e)) {
                    authFailures++
                    ledger.recordSync(src.id, "Sign-in failed. Check email and app password.")
                } else {
                    val netErr = MailSyncBackend.isNetworkFailure(e)
                    if (netErr) retryableFailures++ else problems++
                    ledger.recordSync(
                        src.id,
                        "Sync failed. Check your connection and try again.",
                    )
                }
            }
        }

        // Notify at most ONCE per wallet card after all accounts finish, and only for its newest non-stale statement.
        val today = LocalDate.now()
        for ((card, stmt) in batchLatestByCard.values) {
            val newestStoredDay = ledger.latestStatementEpochDayFor(card.id)
            val dueDate = stmt.dueEpochDay?.let { LocalDate.ofEpochDay(it) }
            val isLatest = newestStoredDay == null || stmt.statementEpochDay >= newestStoredDay
            val isCurrentOrUpcoming = dueDate == null || !dueDate.isBefore(today.minusDays(1))
            if (isLatest && isCurrentOrUpcoming) {
                Reminders.suppressTodayDuplicate(context, card, stmt.dueEpochDay)
                Notifications.showStatement(context, card, stmt)
            }
        }

        if (authFailures == accounts.size) {
            val msg = if (accounts.size == 1) "Sign-in failed. Check the email and app password."
            else "Sign-in failed for all $authFailures connected Gmail accounts."
            return SyncSummary(msg, retryable = false, authFailures = authFailures)
        }
        val summary = buildString {
            append(formatBatchSummary(foundTotal, imported, review, locked, skippedNotInWallet, problems))
            if (authFailures > 0) append(" ($authFailures account sign-in failed.)")
        }
        return SyncSummary(
            summary = summary,
            retryable = retryableFailures > 0 && imported == 0 && foundTotal == 0,
            authFailures = authFailures,
        )
    }

    private fun formatBatchSummary(
        found: Int,
        imported: Int,
        review: Int,
        locked: Int,
        skippedNotInWallet: Int,
        problems: Int,
    ): String {
        if (found == 0) return "No new statements."
        val parts = buildList {
            if (imported > 0) add("$imported imported")
            if (review > 0) add("$review need review")
            if (locked > 0) add("$locked need password")
            if (skippedNotInWallet > 0) add("$skippedNotInWallet skipped (not in wallet)")
            if (problems > 0) add("$problems couldn't be read")
        }
        return if (parts.isEmpty()) "Already up to date." else parts.joinToString(", ") + "."
    }

    private val sessionPasswords = HashMap<String, String>()
    private val sessionSavePassword = HashMap<String, Boolean>()

    /** Pre-filled card metadata extracted from a statement PDF when its card isn't in the app yet. */
    data class CardPrefillData(
        val issuer: String,
        val last4: String? = null,
        val cardNumber: String? = null,
        val expiry: String? = null,
        val cvv: String? = null,
        val network: String? = null,
        val nickname: String? = null,
        val limitPaise: Long? = null,
        val statementEpochDay: Long? = null,
        val dueEpochDay: Long? = null,
        val dueOffsetDays: Int? = null,
        val totalDuePaise: Long? = null,
    )

    /** Result of fixing or importing one PDF: the outcome code and details for interactive flows. */
    data class Outcome(
        val code: String,
        val message: String,
        val statementId: Long? = null,
        val key: String = "",
        val matchedCardId: Long? = null,
        val matchedCardName: String? = null,
        val detectedIssuer: String? = null,
        val detectedLast4: String? = null,
        val sourceCardName: String? = null,
        val statementEpochDay: Long? = null,
        val ageDays: Long? = null,
        val prefill: CardPrefillData? = null,
    )

    /** Retries a kept PDF with a typed password and/or a chosen card. */
    suspend fun fix(
        context: Context,
        key: String,
        password: String?,
        cardId: Long?,
        remember: Boolean,
        allowOldStatement: Boolean = false,
        prefillOnly: Boolean = false,
        expectedIssuer: String? = null,
        expectedLast4: String? = null,
    ): Outcome = mutex.withLock {
        withContext(Dispatchers.IO) {
            val app = CardsApp.from(context)
            val ledger = app.repo.ledger
            val e = ledger.logEntry(key) ?: return@withContext Outcome("error", "That statement isn't in the list any more.")
            val pdf = ledger.pendingPdf(key) ?: return@withContext Outcome("error", "The PDF isn't stored any more. Please upload it again.")
            Pdf.init(context)
            ledger.ensureSeeded()
            val cards = app.repo.activeCards().filter { it.isCredit }
            val mail = MailPdf(e.key, e.msgId, e.subject, e.sender, e.receivedAt, pdf.fileName, pdf.bytes)
            val preferredCard = cardId?.let { id -> cards.firstOrNull { it.id == id } }
            val pw = password?.trim()?.takeIf { it.isNotEmpty() }
            val effectivePw = pw ?: sessionPasswords[key]
            val shouldSavePw = if (pw != null) remember else (sessionSavePassword[key] == true)
            if (pw != null) {
                sessionPasswords[key] = pw
                sessionSavePassword[key] = remember
            }
            val mailSrc = ledger.profileSourceOnce()
            val profBlocked = ledger.profileRequiresAuth(mailSrc) && runCatching { ledger.profileOrThrow(mailSrc) }.isFailure
            val prof = if (profBlocked) PdfProfile() else ledger.profile(mailSrc)
            val r = processOne(
                context = context,
                ledger = ledger,
                cards = cards,
                profile = prof,
                mail = mail,
                extraPasswords = listOfNotNull(effectivePw),
                forceCard = null,
                preferredCard = preferredCard,
                allowOldStatement = allowOldStatement,
                interactive = true,
                notifyImmediately = true,
                prefillOnly = prefillOnly,
                expectedIssuer = expectedIssuer ?: preferredCard?.issuer,
                expectedLast4 = expectedLast4 ?: preferredCard?.last4,
            )
            val resolvedCard = r.card ?: r.outcome.matchedCardId?.let { id -> cards.firstOrNull { it.id == id } }
            val acceptedForCard = resolvedCard != null && r.outcome.code in setOf("imported", "needs_review", "duplicate", "confirm_old_statement")
            if (effectivePw != null && shouldSavePw && r.outcome.code == "locked") {
                sessionPasswords.remove(key)
                sessionSavePassword.remove(key)
            } else if (effectivePw != null && shouldSavePw && acceptedForCard) {
                // Only save the password once we know the exact card it belongs to (never tag to a statement).
                try {
                    ledger.rememberPassword(effectivePw, card = resolvedCard, requireAuth = false)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Do not fail or prompt authentication during statement import if a legacy profile key is locked.
                }
                if (r.outcome.code != "confirm_old_statement") {
                    sessionSavePassword.remove(key)
                }
            } else if (r.outcome.code in setOf("statement_mismatch", "not_statement_bank_doc", "not_valid_statement")) {
                sessionPasswords.remove(key)
                sessionSavePassword.remove(key)
            }
            if (cardId != null && r.outcome.code in setOf("imported", "needs_review") && e.sender.isNotBlank()) {
                ledger.rememberSender(e.sender, cardId)
            }
            r.outcome
        }
    }

    /** Completes a pending interactive import after the user confirms the target card, adds a card, or confirms an old statement. */
    suspend fun confirmImport(
        context: Context,
        key: String,
        cardId: Long,
        allowOldStatement: Boolean = false,
    ): Outcome = mutex.withLock {
        withContext(Dispatchers.IO) {
            val app = CardsApp.from(context)
            val ledger = app.repo.ledger
            val pdf = ledger.pendingPdf(key) ?: return@withContext Outcome("error", "The PDF isn't stored any more. Please upload it again.")
            val e = ledger.logEntry(key)
            Pdf.init(context)
            ledger.ensureSeeded()
            val cards = app.repo.activeCards().filter { it.isCredit }
            val targetCard = cards.firstOrNull { it.id == cardId }
                ?: return@withContext Outcome("error", "Couldn't find that card.")
            val mail = MailPdf(
                key = key,
                msgId = e?.msgId.orEmpty(),
                subject = e?.subject ?: pdf.fileName,
                from = e?.sender.orEmpty(),
                receivedAt = e?.receivedAt ?: System.currentTimeMillis(),
                fileName = pdf.fileName,
                bytes = pdf.bytes,
            )
            val savedPw = sessionPasswords[key]
            val shouldSavePw = sessionSavePassword[key] == true
            val mailSrc = ledger.profileSourceOnce()
            val profBlocked = ledger.profileRequiresAuth(mailSrc) && runCatching { ledger.profileOrThrow(mailSrc) }.isFailure
            val prof = if (profBlocked) PdfProfile() else ledger.profile(mailSrc)
            val r = processOne(
                context = context,
                ledger = ledger,
                cards = cards,
                profile = prof,
                mail = mail,
                extraPasswords = listOfNotNull(savedPw),
                forceCard = null,
                preferredCard = targetCard,
                allowOldStatement = allowOldStatement,
                interactive = true,
                notifyImmediately = true,
            )
            val resolvedCard = r.card ?: r.outcome.matchedCardId?.let { id -> cards.firstOrNull { it.id == id } }
            val acceptedForCard = resolvedCard != null && r.outcome.code in setOf("imported", "needs_review", "duplicate", "confirm_old_statement")
            if (acceptedForCard && savedPw != null && shouldSavePw) {
                try {
                    ledger.rememberPassword(savedPw, card = resolvedCard, requireAuth = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Do not fail or prompt authentication during statement import if a legacy profile key is locked.
                }
                if (r.outcome.code != "confirm_old_statement") {
                    sessionSavePassword.remove(key)
                }
            }
            if (r.outcome.code in setOf("imported", "needs_review") && e?.sender?.isNotBlank() == true) {
                ledger.rememberSender(e.sender, cardId)
            }
            r.outcome
        }
    }

    /** Discards a kept pending PDF and clears any in-memory session password when the user cancels a prompt. */
    suspend fun discardPending(context: Context, key: String) = withContext(Dispatchers.IO) {
        sessionPasswords.remove(key)
        sessionSavePassword.remove(key)
        if (key.isNotBlank()) {
            CardsApp.from(context).repo.ledger.dropPdf(key)
        }
    }

    data class RetryLockedResult(
        val unlocked: Int,
        val remaining: Int,
    )

    /**
     * Re-tries every mail/shared statement currently waiting with outcome == "locked" using the
     * latest saved PDF password profile. Safe to call after adding, editing, or linking a password
     * in the PDF Passwords screen.
     */
    suspend fun retryLockedStatements(context: Context): RetryLockedResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            val app = CardsApp.from(context)
            val ledger = app.repo.ledger
            val lockedEntries = ledger.lockedLogEntries()
            if (lockedEntries.isEmpty()) return@withContext RetryLockedResult(unlocked = 0, remaining = 0)
            val cards = app.repo.activeCards().filter { it.isCredit }
            if (cards.isEmpty()) return@withContext RetryLockedResult(unlocked = 0, remaining = lockedEntries.size)

            Pdf.init(context)
            ledger.ensureSeeded()
            val profileSrc = ledger.profileSourceOnce()
            val profBlocked = ledger.profileRequiresAuth(profileSrc) && runCatching { ledger.profileOrThrow(profileSrc) }.isFailure
            val profile = if (profBlocked) PdfProfile() else ledger.profile(profileSrc)

            var unlocked = 0
            var remaining = 0
            val unlockedLatest = HashMap<Long, Pair<Card, Statement>>()
            for (entry in lockedEntries) {
                val pdf = ledger.pendingPdf(entry.key) ?: continue
                val mail = MailPdf(
                    key = entry.key,
                    msgId = entry.msgId,
                    subject = entry.subject,
                    from = entry.sender,
                    receivedAt = entry.receivedAt,
                    fileName = pdf.fileName,
                    bytes = pdf.bytes,
                )
                val r = try {
                    processOne(
                        context = context,
                        ledger = ledger,
                        cards = cards,
                        profile = profile,
                        mail = mail,
                        interactive = false,
                        notifyImmediately = false,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    remaining++
                    continue
                }
                when (r.outcome.code) {
                    "locked" -> remaining++
                    "imported", "needs_review" -> {
                        unlocked++
                        val c = r.card
                        val s = r.statement
                        if (c != null && s != null) {
                            val prev = unlockedLatest[c.id]?.second
                            if (prev == null || s.statementEpochDay >= prev.statementEpochDay) {
                                unlockedLatest[c.id] = c to s
                            }
                        }
                    }
                    else -> {
                        // Opened successfully (e.g. duplicate, card_not_in_app, non-statement).
                        if (r.outcome.code == "card_not_in_app" || r.outcome.code == "duplicate" || r.outcome.code == "duplicate_reprocess") {
                            unlocked++
                        }
                    }
                }
            }
            val today = LocalDate.now()
            for ((card, stmt) in unlockedLatest.values) {
                val newestStoredDay = ledger.latestStatementEpochDayFor(card.id)
                val dueDate = stmt.dueEpochDay?.let { LocalDate.ofEpochDay(it) }
                val isLatest = newestStoredDay == null || stmt.statementEpochDay >= newestStoredDay
                val isCurrentOrUpcoming = dueDate == null || !dueDate.isBefore(today.minusDays(1))
                if (isLatest && isCurrentOrUpcoming) {
                    Reminders.suppressTodayDuplicate(context, card, stmt.dueEpochDay)
                    Notifications.showStatement(context, card, stmt)
                }
            }
            RetryLockedResult(unlocked = unlocked, remaining = remaining)
        }
    }

    /** Imports a PDF picked from Files or shared from another app, through the same pipeline as email. */
    suspend fun importFile(
        context: Context,
        fileName: String,
        bytes: ByteArray,
        preferredCardId: Long? = null,
        allowOldStatement: Boolean = false,
        prefillOnly: Boolean = false,
        expectedIssuer: String? = null,
        expectedLast4: String? = null,
    ): Outcome = mutex.withLock {
        withContext(Dispatchers.IO) {
            val app = CardsApp.from(context)
            // Exception: 100% offline statement PDF import & parsing stays enabled even in Complete Data Lockdown.
            val ledger = app.repo.ledger
            Pdf.init(context)
            ledger.ensureSeeded()
            val cards = app.repo.activeCards().filter { it.isCredit }
            val mail = MailPdf("file:" + Pdf.sha256(bytes), "", fileName, "", System.currentTimeMillis(), fileName, bytes)
            val mailSrc = ledger.profileSourceOnce()
            val profBlocked = ledger.profileRequiresAuth(mailSrc) && runCatching { ledger.profileOrThrow(mailSrc) }.isFailure
            val prof = if (profBlocked) PdfProfile() else ledger.profile(mailSrc)
            val preferredCard = preferredCardId?.let { id -> cards.firstOrNull { it.id == id } }
            val r = processOne(
                context = context,
                ledger = ledger,
                cards = cards,
                profile = prof,
                mail = mail,
                preferredCard = preferredCard,
                allowOldStatement = allowOldStatement,
                interactive = true,
                notifyImmediately = true,
                prefillOnly = prefillOnly,
                expectedIssuer = expectedIssuer ?: preferredCard?.issuer,
                expectedLast4 = expectedLast4 ?: preferredCard?.last4,
            )
            r.outcome
        }
    }

    /** Re-runs parsing for a duplicate PDF after the user explicitly confirms replacement. */
    suspend fun reprocessDuplicate(context: Context, key: String): Outcome = mutex.withLock {
        withContext(Dispatchers.IO) {
            val app = CardsApp.from(context)
            val ledger = app.repo.ledger
            val pending = ledger.pendingPdf(key)
                ?: run {
                    ledger.dropPdf(key)
                    return@withContext Outcome("error", "The PDF is no longer available. Please upload it again.")
                }
            val hash = Pdf.sha256(pending.bytes)
            val existing = ledger.statementByHash(hash)
                ?: run {
                    ledger.dropPdf(key)
                    return@withContext Outcome("error", "The existing statement could not be found.")
                }
            val card = app.repo.cardOnce(existing.cardId)?.takeIf { it.isCredit }
                ?: run {
                    ledger.dropPdf(key)
                    return@withContext Outcome("error", "The card for this statement is no longer available.")
                }
            val cards = (app.repo.activeCards() + card).distinctBy { it.id }

            Pdf.init(context)
            ledger.ensureSeeded()
            val source = ledger.profileSourceOnce()
            val profile = if (
                ledger.profileRequiresAuth(source) &&
                runCatching { ledger.profileOrThrow(source) }.isFailure
            ) {
                PdfProfile()
            } else {
                ledger.profile(source)
            }
            val mail = MailPdf(
                key = key,
                msgId = existing.sourceMsgId,
                fileName = pending.fileName,
                from = "",
                receivedAt = System.currentTimeMillis(),
                subject = pending.fileName,
                bytes = pending.bytes,
            )
            try {
                processOne(
                    context = context,
                    ledger = ledger,
                    cards = cards,
                    profile = profile,
                    mail = mail,
                    forceCard = null,
                    preferredCard = card,
                    allowOldStatement = true,
                    interactive = true,
                    notifyImmediately = true,
                    replaceExistingStatementId = existing.id,
                ).outcome
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ledger.dropPdf(key)
                Outcome("error", "The statement could not be reprocessed. Please review the saved statement.")
            } catch (_: OutOfMemoryError) {
                ledger.dropPdf(key)
                Outcome("error", "The PDF is too large to reprocess. Please review the saved statement.")
            }
        }
    }

    private data class ProcessResult(val outcome: Outcome, val card: Card? = null, val statement: Statement? = null)

    /**
     * [processOne] for the sync loop: a PDF that throws (parser bug, out of memory) is logged as an error so
     * it isn't fetched again on every sync (Retry failed brings it back), and the rest of the batch carries on.
     */
    private suspend fun processSafelyWithStatement(
        context: Context,
        ledger: Ledger,
        cards: List<Card>,
        profile: PdfProfile,
        mail: MailPdf,
    ): Pair<String, Pair<Card, Statement>?> =
        try {
            val r = processOne(context, ledger, cards, profile, mail, interactive = false, notifyImmediately = false)
            if (r.card != null && r.outcome.code in setOf("imported", "needs_review", "duplicate", "duplicate_reprocess")) {
                Notifications.cancelMissingStatement(context, r.card.id)
            } else if (r.outcome.code in setOf("locked", "unmatched")) {
                val detected = Issuers.bySender(mail.from) ?: Issuers.detect(mail.subject)?.let { Issuers.byName(it) }
                if (detected != null) {
                    val mentionedLast4s = com.devanandsb.ccmanager.reminders.MissingStatementChecker.emailLast4s(mail.subject)
                    cards.filter {
                        Issuers.sameIssuer(it.issuer, detected.name) &&
                            (mentionedLast4s.isEmpty() || it.last4 in mentionedLast4s)
                    }.forEach { Notifications.cancelMissingStatement(context, it.id) }
                }
            }
            val pair = if (r.card != null && r.statement != null) r.card to r.statement else null
            r.outcome.code to pair
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            logError(ledger, mail, "Couldn't read this PDF.") to null
        } catch (_: OutOfMemoryError) {
            logError(ledger, mail, "Too large to read on this phone") to null
        }

    private suspend fun logError(ledger: Ledger, mail: MailPdf, detail: String): String {
        ledger.log(ImportLog(mail.key, mail.msgId, mail.subject, mail.from, mail.receivedAt, "error", detail))
        return "error"
    }

    private suspend fun processOne(
        context: Context,
        ledger: Ledger,
        cards: List<Card>,
        profile: PdfProfile,
        mail: MailPdf,
        extraPasswords: List<String> = emptyList(),
        forceCard: Card? = null,
        preferredCard: Card? = null,
        allowOldStatement: Boolean = false,
        interactive: Boolean = mail.key.startsWith("file:"),
        notifyImmediately: Boolean = true,
        replaceExistingStatementId: Long? = null,
        prefillOnly: Boolean = false,
        expectedIssuer: String? = null,
        expectedLast4: String? = null,
    ): ProcessResult {
        suspend fun done(
            outcome: String,
            detail: String,
            message: String,
            statementId: Long? = null,
            keep: Boolean = false,
            returnKey: String = mail.key,
            matchedCardId: Long? = null,
            matchedCardName: String? = null,
            detectedIssuer: String? = null,
            detectedLast4: String? = null,
            sourceCardName: String? = null,
            statementEpochDay: Long? = null,
            ageDays: Long? = null,
            prefill: CardPrefillData? = null,
        ): ProcessResult {
            ledger.log(ImportLog(mail.key, mail.msgId, mail.subject, mail.from, mail.receivedAt, outcome, detail, statementId))
            if (keep) {
                ledger.keepPdf(mail.key, mail.fileName, mail.bytes)
            } else {
                ledger.dropPdf(mail.key)
                sessionPasswords.remove(mail.key)
                sessionSavePassword.remove(mail.key)
            }
            return ProcessResult(
                Outcome(
                    code = outcome,
                    message = message,
                    statementId = statementId,
                    key = returnKey,
                    matchedCardId = matchedCardId,
                    matchedCardName = matchedCardName,
                    detectedIssuer = detectedIssuer,
                    detectedLast4 = detectedLast4,
                    sourceCardName = sourceCardName,
                    statementEpochDay = statementEpochDay,
                    ageDays = ageDays,
                    prefill = prefill,
                ),
            )
        }

        val hash = Pdf.sha256(mail.bytes)
        val existingByHash = ledger.statementByHash(hash)
        val isDuplicatePdf = existingByHash != null && existingByHash.id != replaceExistingStatementId
        if (!prefillOnly && isDuplicatePdf) {
            // Backfill the unlocked PDF copy for older statements imported before PDF storage existed.
            val missingCopy = !com.devanandsb.ccmanager.data.StatementPdfStore.hasPdf(context, existingByHash.id)
            if (missingCopy) {
                val targetCard = cards.firstOrNull { it.id == existingByHash.cardId }
                val backfillCandidates = if (!Pdf.isPasswordProtected(mail.bytes)) {
                    listOf("")
                } else {
                    val last4s = listOfNotNull(targetCard?.last4) + cards.map { it.last4 }
                    val bankIds = targetCard?.let { tc ->
                        cards.filter { Issuers.sameIssuer(it.issuer, tc.issuer) }.map { it.id }
                    }.orEmpty()
                    (
                        listOf("") + extraPasswords + Passwords.candidates(
                            profile = profile,
                            last4s = last4s.distinct(),
                            targetCardId = targetCard?.id,
                            priorityCardIds = bankIds,
                        )
                        ).distinct()
                }
                val workingPw = backfillCandidates.firstOrNull { pw ->
                    runCatching {
                        com.tom_roush.pdfbox.pdmodel.PDDocument.load(mail.bytes, pw).use { true }
                    }.getOrDefault(false)
                }
                if (workingPw == null) {
                    return done(
                        "locked",
                        "Enter the password to save a viewable copy of this statement PDF.",
                        "It's password-protected. Enter the password to save its PDF copy.",
                        keep = true,
                    )
                }
                val savedCopy = com.devanandsb.ccmanager.data.StatementPdfStore.saveUnlocked(
                    context,
                    existingByHash.id,
                    mail.bytes,
                    workingPw,
                )
                return done(
                    "duplicate",
                    if (savedCopy) "This statement already exists. PDF saved for viewing." else "This statement already exists.",
                    if (savedCopy) "This statement already exists. PDF saved for viewing." else "This statement already exists.",
                    keep = false,
                )
            }
            return done(
                "duplicate",
                "This statement already exists.",
                "This statement already exists.",
                keep = false,
            )
        }

        // A card you picked for this sender before wins over guessing by bank.
        val remembered = if (forceCard == null) ledger.cardForSender(mail.from)?.let { id -> cards.firstOrNull { it.id == id } } else null
        val hintCard = forceCard ?: preferredCard ?: remembered
        val issuer = hintCard?.let { Issuers.byName(it.issuer) }
            ?: Issuers.bySender(mail.from)
            ?: Issuers.detect(mail.subject)?.let { Issuers.byName(it) }
        val sameBankCards = if (issuer != null) {
            cards.filter { Issuers.sameIssuer(it.issuer, issuer.name) }
        } else {
            emptyList()
        }
        val issuerCards = forceCard?.let { listOf(it) } ?: sameBankCards.ifEmpty { cards }
        val sameBankCardIds = sameBankCards.map { it.id }.toSet()
        val hasBankPassword = sameBankCardIds.isNotEmpty() &&
            profile.cardPasswords.any { it.cardId != null && it.cardId in sameBankCardIds && it.password.isNotBlank() }
        // Unencrypted PDFs (no user password) open directly without touching saved passwords.
        // Only encrypted PDFs look up and try the card/bank password candidates to decrypt.
        val isEncrypted = Pdf.isPasswordProtected(mail.bytes)
        val candidates = if (!isEncrypted) {
            emptyList()
        } else {
            val orderedLast4s = buildList {
                preferredCard?.last4?.let { add(it) }
                issuerCards.forEach { add(it.last4) }
                cards.forEach { add(it.last4) }
            }.distinct()
            (
                extraPasswords + Passwords.candidates(
                    profile = profile,
                    last4s = orderedLast4s,
                    targetCardId = hintCard?.id,
                    priorityCardIds = issuerCards.map { it.id },
                )
                ).distinct()
        }

        var usedPassword = ""
        var (text, pages) = when (
            val r = Pdf.extractWithOcrFallback(
                context = context,
                bytes = mail.bytes,
                candidates = candidates,
                hasExplicitAttempt = extraPasswords.isNotEmpty(),
            )
        ) {
            is Pdf.Result.Text -> {
                usedPassword = r.usedPassword
                r.text to r.pages
            }
            Pdf.Result.Locked -> {
                val lockedDetail = when {
                    extraPasswords.isNotEmpty() -> "That password didn't work."
                    issuer != null && !hasBankPassword -> "No PDF password saved for ${issuer.name}. Add it in PDF Passwords."
                    issuer != null && hasBankPassword -> "Saved password for ${issuer.name} didn't work. Edit it in PDF Passwords."
                    else -> "Password-protected. Add it in PDF Passwords or tap to enter."
                }
                val lockedMessage = when {
                    extraPasswords.isNotEmpty() -> "That password didn't work."
                    issuer != null && !hasBankPassword -> "No PDF password saved for ${issuer.name}."
                    else -> "It's password-protected."
                }
                return done(
                    "locked",
                    lockedDetail,
                    lockedMessage,
                    keep = true,
                )
            }
            is Pdf.Result.Failed -> return done("error", r.reason, "Couldn't open the PDF.")
        }
        if (text.isBlank()) return done("unparsed", "No text in the PDF (scanned image?)", "There's no text in this PDF.")

        // Mail date anchors statements that print dates without a year; a picked file has no useful date.
        val received = if (mail.key.startsWith("file:")) null
        else java.time.Instant.ofEpochMilli(mail.receivedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val emailSummary = if (mail.bodyText.isNotBlank()) EmailSummaryParser.parse(mail.bodyText, received) else null

        // Extract bank name and masked last-4 digits before full parsing.
        var pdfIssuer = Issuers.detect(text)
        val senderIssuer = Issuers.bySender(mail.from)?.name
        var pdfLast4s = Text.allLast4s(text)
        var candidateLast4s = pdfLast4s.ifEmpty { listOfNotNull(emailSummary?.last4) }
        var effIssuer = Issuers.canonical(pdfIssuer ?: senderIssuer)

        // Distinguish bank non-statement PDFs and unrelated PDFs before card matching / parsing.
        // Re-check with parsed structure (and page-1 OCR if header is an image) so real statements
        // with image logos or non-standard layouts are never falsely rejected offline.
        var classifyText = text
        var classifyPages = pages
        var didPage1Ocr = false
        var docType = StatementDocumentClassifier.classify(
            rawText = classifyText,
            detectedIssuer = pdfIssuer,
            senderIssuer = senderIssuer,
        )
        if (docType !is StatementDocumentType.Statement) {
            val probe = runCatching {
                Parsers.resolve(effIssuer ?: "Other", classifyText).parse(classifyText, received, classifyPages)
            }.getOrNull()
            val probeHasSummary = probe != null && probe.totalDuePaise != null && (
                probe.dueDate != null ||
                    probe.statementDate != null ||
                    probe.creditLimitPaise != null ||
                    probe.minDuePaise != null
                )
            val probeTxnCount = probe?.lines?.size ?: 0
            docType = StatementDocumentClassifier.classify(
                rawText = classifyText,
                detectedIssuer = pdfIssuer,
                senderIssuer = senderIssuer,
                hasParsedSummaryFields = probeHasSummary,
                parsedTransactionCount = probeTxnCount,
            )
            val p1VecText = pages.firstOrNull { it.page == 1 }?.spans?.joinToString(" ") { it.text }.orEmpty()
            val p1HasData = p1VecText.any(Char::isDigit) && (
                Text.signedHeaderAmounts(p1VecText).isNotEmpty() || Text.dateTokens(p1VecText).isNotEmpty()
                )
            val p1MissingLabels = com.devanandsb.ccmanager.statementparser.data.extractor.MlKitOcrFallbackExtractor
                .hasMissingBillingLabels(p1VecText, p1HasData)
            val shouldRunP1Ocr = docType !is StatementDocumentType.Statement && (
                pages.any { it.page == 1 && it.hasEmbeddedImages } ||
                    p1MissingLabels ||
                    (docType is StatementDocumentType.NotValidStatement && p1HasData)
                )
            if (shouldRunP1Ocr) {
                didPage1Ocr = true
                val recoveredP1 = Pdf.recoverImagePagesWithOcr(
                    context = context,
                    bytes = mail.bytes,
                    candidates = candidates,
                    baseText = text,
                    basePages = pages,
                    pagesToOcr = setOf(1),
                    hasExplicitAttempt = extraPasswords.isNotEmpty(),
                )
                if (recoveredP1 != null && recoveredP1.text.isNotBlank()) {
                    classifyText = recoveredP1.text
                    classifyPages = recoveredP1.pages
                    // Carry Page 1 OCR forward into card matching, prefill, and parsing so outlined
                    // headers / logos (e.g. CSB Bank Jupiter Edge+) are never discarded after classification.
                    text = recoveredP1.text
                    pages = recoveredP1.pages
                    val ocrIssuer = Issuers.detect(classifyText) ?: pdfIssuer
                    pdfIssuer = ocrIssuer
                    pdfLast4s = Text.allLast4s(classifyText).ifEmpty { pdfLast4s }
                    candidateLast4s = pdfLast4s.ifEmpty { listOfNotNull(emailSummary?.last4) }
                    effIssuer = Issuers.canonical(pdfIssuer ?: senderIssuer)
                    val ocrProbe = runCatching {
                        Parsers.resolve(ocrIssuer ?: "Other", classifyText).parse(classifyText, received, classifyPages)
                    }.getOrNull()
                    val ocrHasSummary = ocrProbe != null && ocrProbe.totalDuePaise != null && (
                        ocrProbe.dueDate != null ||
                            ocrProbe.statementDate != null ||
                            ocrProbe.creditLimitPaise != null ||
                            ocrProbe.minDuePaise != null
                        )
                    docType = StatementDocumentClassifier.classify(
                        rawText = classifyText,
                        detectedIssuer = ocrIssuer,
                        senderIssuer = senderIssuer,
                        hasParsedSummaryFields = ocrHasSummary,
                        parsedTransactionCount = ocrProbe?.lines?.size ?: 0,
                    )
                }
            }
        }
        when (val finalDocType = docType) {
            is StatementDocumentType.BankDocumentNotStatement -> {
                val msg = finalDocType.message()
                return done(
                    outcome = "not_statement_bank_doc",
                    detail = msg,
                    message = msg,
                    keep = false,
                    detectedIssuer = finalDocType.bankName,
                )
            }
            StatementDocumentType.NotValidStatement -> {
                val msg = StatementDocumentType.NotValidStatement.MESSAGE
                return done(
                    outcome = "not_valid_statement",
                    detail = msg,
                    message = msg,
                    keep = false,
                )
            }
            StatementDocumentType.Statement -> Unit
        }

        val safeRemembered = remembered?.takeIf { c ->
            (effIssuer == null || Issuers.sameIssuer(c.issuer, effIssuer)) &&
                (candidateLast4s.isEmpty() || c.last4 in candidateLast4s)
        }

        if (prefillOnly) {
            val prefillIssuerHint = if (didPage1Ocr) Issuers.detect(classifyText) ?: effIssuer else effIssuer
            val prefillLast4Hints = if (didPage1Ocr) Text.allLast4s(classifyText).ifEmpty { candidateLast4s } else candidateLast4s
            val prefillAliases = runCatching {
                LocalLayoutHintStore(context).getHints(prefillIssuerHint.orEmpty()).toAliasMap()
            }.getOrDefault(emptyMap())
            var prefill = extractCardPrefill(classifyText, classifyPages, prefillIssuerHint, prefillLast4Hints, received, emailSummary, prefillAliases)
            val vLimit = prefill.limitPaise
            val vTotal = prefill.totalDuePaise
            val prefillLimitSuspicious = vLimit != null && (
                (vTotal != null && vTotal > 0L && vLimit < vTotal) ||
                    (vTotal != null && vLimit == vTotal && vLimit % 100_000L != 0L) ||
                    vLimit < 100_000L
                )
            val prefillTotalSuspicious = vTotal != null && vLimit != null &&
                vTotal == vLimit && vLimit >= 500_000L
            val missingCriticalPrefill = vLimit == null ||
                vTotal == null ||
                prefill.dueEpochDay == null ||
                prefill.statementEpochDay == null ||
                prefillLimitSuspicious ||
                prefillTotalSuspicious
            val p1HasImage = pages.any { it.page == 1 && it.hasEmbeddedImages }
            if (missingCriticalPrefill && p1HasImage && !didPage1Ocr) {
                val recovered = Pdf.recoverImagePagesWithOcr(
                    context = context,
                    bytes = mail.bytes,
                    candidates = candidates,
                    baseText = text,
                    basePages = pages,
                    pagesToOcr = setOf(1),
                    hasExplicitAttempt = extraPasswords.isNotEmpty(),
                )
                if (recovered != null) {
                    val ocrPrefill = extractCardPrefill(
                        recovered.text,
                        recovered.pages,
                        Issuers.detect(recovered.text) ?: effIssuer,
                        Text.allLast4s(recovered.text).ifEmpty { candidateLast4s },
                        received,
                        emailSummary,
                        prefillAliases,
                    )
                    val oLimit = ocrPrefill.limitPaise
                    val oTotal = ocrPrefill.totalDuePaise
                    val ocrLimitPlausible = oLimit != null && oLimit >= 100_000L &&
                        (oTotal == null || oLimit >= oTotal)
                    val ocrTotalPlausible = oTotal != null &&
                        (oLimit == null || oTotal != oLimit || oLimit < 500_000L)
                    prefill = prefill.copy(
                        issuer = if (prefill.issuer == "Other") ocrPrefill.issuer else prefill.issuer,
                        last4 = prefill.last4 ?: ocrPrefill.last4,
                        cardNumber = prefill.cardNumber ?: ocrPrefill.cardNumber,
                        expiry = prefill.expiry ?: ocrPrefill.expiry,
                        cvv = prefill.cvv ?: ocrPrefill.cvv,
                        network = prefill.network ?: ocrPrefill.network,
                        nickname = prefill.nickname ?: ocrPrefill.nickname,
                        limitPaise = if (vLimit == null || (prefillLimitSuspicious && ocrLimitPlausible)) {
                            oLimit ?: vLimit
                        } else vLimit,
                        statementEpochDay = prefill.statementEpochDay ?: ocrPrefill.statementEpochDay,
                        dueEpochDay = prefill.dueEpochDay ?: ocrPrefill.dueEpochDay,
                        dueOffsetDays = prefill.dueOffsetDays ?: ocrPrefill.dueOffsetDays,
                        totalDuePaise = if (vTotal == null || (prefillTotalSuspicious && ocrTotalPlausible)) {
                            oTotal ?: vTotal
                        } else vTotal,
                    )
                }
            }
            val detectedIssuer = Issuers.canonical(prefill.issuer.takeIf { it != "Other" } ?: effIssuer)
            val detectedLast4s = (listOfNotNull(prefill.last4, prefill.cardNumber?.takeLast(4)) + candidateLast4s)
                .filter { it.length == 4 && it.all(Char::isDigit) }
                .distinct()
            val cleanExpIssuer = expectedIssuer?.trim()?.takeIf { it.isNotBlank() && it != "Other" }
                ?.let { Issuers.canonical(it) ?: it }
            val cleanExpLast4 = normalizeCardLast4(expectedLast4)

            val detectedDesc = listOfNotNull(
                detectedIssuer?.takeIf { it != "Other" },
                detectedLast4s.firstOrNull()?.let { "•• $it" },
            ).joinToString(" ").ifBlank { "unknown card" }
            val expectedDesc = listOfNotNull(
                cleanExpIssuer,
                cleanExpLast4?.let { "•• $it" },
            ).joinToString(" ").ifBlank { "this card" }

            if (cleanExpIssuer != null && cleanExpLast4 != null) {
                val matches = verifyStatementMatchesExpected(
                    expectedIssuer = cleanExpIssuer,
                    expectedLast4 = cleanExpLast4,
                    pdfIssuer = detectedIssuer,
                    senderIssuer = senderIssuer,
                    candidateLast4s = detectedLast4s,
                    text = text,
                )
                if (!matches) {
                    return done(
                        outcome = "statement_mismatch",
                        detail = "Statement ($detectedDesc) doesn't match $expectedDesc.",
                        message = "This statement doesn't belong to this card. Statement shows $detectedDesc, expected $expectedDesc.",
                        keep = false,
                        detectedIssuer = detectedIssuer,
                        detectedLast4 = detectedLast4s.firstOrNull(),
                    )
                }
            } else if (cleanExpIssuer != null) {
                if (detectedIssuer == null || !Issuers.matchesWithCobrand(cleanExpIssuer, detectedIssuer, text)) {
                    return done(
                        outcome = "statement_mismatch",
                        detail = "Statement ($detectedDesc) doesn't match bank $cleanExpIssuer.",
                        message = "This statement doesn't belong to this card. Statement shows $detectedDesc, expected $expectedDesc.",
                        keep = false,
                        detectedIssuer = detectedIssuer,
                        detectedLast4 = detectedLast4s.firstOrNull(),
                    )
                }
            } else if (cleanExpLast4 != null) {
                val headerText = text.lines().take(35).joinToString("\n")
                val last4Ok = if (detectedLast4s.isNotEmpty()) {
                    cleanExpLast4 in detectedLast4s
                } else {
                    Regex("(?<!\\d)${Regex.escape(cleanExpLast4)}(?!\\d)").containsMatchIn(headerText)
                }
                if (!last4Ok) {
                    return done(
                        outcome = "statement_mismatch",
                        detail = "Statement ($detectedDesc) doesn't match •• $cleanExpLast4.",
                        message = "This statement doesn't belong to this card. Statement shows $detectedDesc, expected $expectedDesc.",
                        keep = false,
                        detectedIssuer = detectedIssuer,
                        detectedLast4 = detectedLast4s.firstOrNull(),
                    )
                }
            } else if (detectedIssuer == null || detectedLast4s.isEmpty()) {
                return done(
                    outcome = "statement_mismatch",
                    detail = "Couldn't verify both bank name and last 4 digits from this statement.",
                    message = "This statement doesn't belong to this card — couldn't verify both bank name and last 4 digits.",
                    keep = false,
                    detectedIssuer = detectedIssuer,
                    detectedLast4 = detectedLast4s.firstOrNull(),
                )
            }

            val hasAnyData = prefill.issuer != "Other" ||
                prefill.last4 != null ||
                prefill.cardNumber != null ||
                prefill.network != null ||
                prefill.limitPaise != null ||
                prefill.statementEpochDay != null ||
                prefill.dueEpochDay != null ||
                prefill.totalDuePaise != null
            return if (hasAnyData) {
                val alignedPrefill = if (cleanExpLast4 != null && cleanExpLast4 in detectedLast4s && prefill.last4 != cleanExpLast4) {
                    prefill.copy(last4 = cleanExpLast4)
                } else {
                    prefill
                }
                val cardDescriptor = buildString {
                    if (alignedPrefill.issuer != "Other") append(alignedPrefill.issuer)
                    alignedPrefill.last4?.let {
                        if (isNotEmpty()) append(' ')
                        append("•• ").append(it)
                    }
                }.ifBlank { "card" }
                val keepForSave = !isDuplicatePdf
                done(
                    outcome = "prefill_ready",
                    detail = "Extracted details for $cardDescriptor.",
                    message = "Statement details extracted.",
                    keep = keepForSave,
                    returnKey = if (keepForSave) mail.key else "",
                    detectedIssuer = alignedPrefill.issuer,
                    detectedLast4 = alignedPrefill.last4,
                    prefill = alignedPrefill,
                )
            } else {
                done(
                    outcome = "unparsed",
                    detail = "Couldn't read card details from this PDF.",
                    message = "Couldn't extract card details from this statement.",
                )
            }
        }

        var reassignedFromName: String? = null
        val card: Card? = if (forceCard != null) {
            forceCard
        } else if (interactive && preferredCard != null) {
            val expIssuer = expectedIssuer?.trim()?.takeIf { it.isNotBlank() && it != "Other" }
                ?.let { Issuers.canonical(it) ?: it }
                ?: preferredCard.issuer
            val expLast4 = normalizeCardLast4(expectedLast4) ?: preferredCard.last4
            val checkingSameCard = Issuers.sameIssuer(expIssuer, preferredCard.issuer) && expLast4 == preferredCard.last4
            val matchesPreferred = verifyStatementMatchesExpected(
                expectedIssuer = expIssuer,
                expectedLast4 = expLast4,
                pdfIssuer = pdfIssuer,
                senderIssuer = senderIssuer,
                candidateLast4s = candidateLast4s,
                text = text,
                expectedNickname = if (checkingSameCard) preferredCard.nickname else null,
            )
            if (matchesPreferred) {
                preferredCard
            } else {
                // Belongs to a different card in the wallet? Assign it directly to that card.
                val otherMatch = matchWalletCardStrict(
                    walletCards = cards.filter { it.id != preferredCard.id },
                    pdfIssuer = pdfIssuer,
                    senderIssuer = senderIssuer,
                    candidateLast4s = candidateLast4s,
                    text = text,
                    rememberedCard = safeRemembered?.takeIf { it.id != preferredCard.id },
                )
                if (otherMatch != null) {
                    reassignedFromName = preferredCard.nickname
                    otherMatch
                } else {
                    null
                }
            }
        } else {
            matchWalletCardStrict(cards, pdfIssuer, senderIssuer, candidateLast4s, text, safeRemembered)
        }

        if (card == null) {
            var resolvedIssuer = effIssuer
            var resolvedLast4s = candidateLast4s
            var resolvedVariant = resolvedIssuer?.let { detectProductVariant(it, text) }
            if (interactive) {
                val aliases = runCatching {
                    LocalLayoutHintStore(context).getHints(resolvedIssuer.orEmpty()).toAliasMap()
                }.getOrDefault(emptyMap())
                var prefill = extractCardPrefill(text, pages, resolvedIssuer, resolvedLast4s, received, emailSummary, aliases)
                val p1HasImage = pages.any { it.page == 1 && it.hasEmbeddedImages }
                val prefillNeedsOcr = resolvedIssuer == null ||
                    resolvedLast4s.isEmpty() ||
                    prefill.limitPaise == null ||
                    prefill.totalDuePaise == null ||
                    prefill.dueEpochDay == null ||
                    prefill.statementEpochDay == null
                if (prefillNeedsOcr && p1HasImage && !didPage1Ocr) {
                    val recovered = Pdf.recoverImagePagesWithOcr(
                        context = context,
                        bytes = mail.bytes,
                        candidates = candidates,
                        baseText = text,
                        basePages = pages,
                        pagesToOcr = setOf(1),
                        hasExplicitAttempt = extraPasswords.isNotEmpty(),
                    )
                    if (recovered != null && recovered.text.isNotBlank()) {
                        val ocrIssuer = Issuers.detect(recovered.text) ?: resolvedIssuer
                        val ocrLast4s = Text.allLast4s(recovered.text).ifEmpty { resolvedLast4s }
                        resolvedIssuer = Issuers.canonical(ocrIssuer ?: senderIssuer)
                        resolvedLast4s = ocrLast4s
                        resolvedVariant = resolvedIssuer?.let { detectProductVariant(it, recovered.text) } ?: resolvedVariant
                        val ocrPrefill = extractCardPrefill(
                            recovered.text,
                            recovered.pages,
                            resolvedIssuer,
                            resolvedLast4s,
                            received,
                            emailSummary,
                            aliases,
                        )
                        prefill = prefill.copy(
                            issuer = if (prefill.issuer == "Other") ocrPrefill.issuer else prefill.issuer,
                            last4 = prefill.last4 ?: ocrPrefill.last4,
                            limitPaise = prefill.limitPaise ?: ocrPrefill.limitPaise,
                            totalDuePaise = prefill.totalDuePaise ?: ocrPrefill.totalDuePaise,
                            statementEpochDay = prefill.statementEpochDay ?: ocrPrefill.statementEpochDay,
                            dueEpochDay = prefill.dueEpochDay ?: ocrPrefill.dueEpochDay,
                            dueOffsetDays = prefill.dueOffsetDays ?: ocrPrefill.dueOffsetDays,
                        )
                    }
                }
                val cardDescriptor = buildString {
                    if (prefill.issuer != "Other") append(prefill.issuer)
                    if (!resolvedVariant.isNullOrBlank()) {
                        if (isNotEmpty()) append(' ')
                        append(resolvedVariant)
                    }
                    prefill.last4?.let {
                        if (isNotEmpty()) append(' ')
                        append("•• ").append(it)
                    }
                }.ifBlank { "this card" }
                val hasVerifiedIdentity = resolvedIssuer != null && resolvedLast4s.isNotEmpty()
                if (hasVerifiedIdentity) {
                    return done(
                        outcome = "card_not_in_app",
                        detail = "Card $cardDescriptor is not in your wallet.",
                        message = "This statement is for $cardDescriptor, which isn't in your wallet yet.",
                        keep = true,
                        detectedIssuer = prefill.issuer,
                        detectedLast4 = prefill.last4,
                        prefill = prefill,
                    )
                }
                return done(
                    outcome = "statement_mismatch",
                    detail = "Couldn't verify both bank name and last 4 digits from this statement.",
                    message = "This statement doesn't belong to any card in your wallet — couldn't verify both bank name and last 4 digits.",
                    keep = false,
                    detectedIssuer = resolvedIssuer,
                    detectedLast4 = resolvedLast4s.firstOrNull(),
                )
            } else {
                val hintBank = resolvedIssuer?.let { "$it " } ?: ""
                val hintLast4 = resolvedLast4s.firstOrNull()
                val hasVerifiedIdentity = resolvedIssuer != null && hintLast4 != null
                if (hasVerifiedIdentity) {
                    val sig = discoveredCardKey(resolvedIssuer, hintLast4, resolvedVariant)
                    val ignored = runCatching { CardsApp.from(context).prefs.ignoredDiscoveredCards }.getOrDefault(emptySet())
                    if (!isDiscoveredCardIgnored(ignored, resolvedIssuer, hintLast4, resolvedVariant)) {
                        val label = listOfNotNull(
                            resolvedIssuer.takeIf { it != "Other" },
                            resolvedVariant,
                            "•• $hintLast4",
                        ).joinToString(" ")
                        return done(
                            outcome = "card_not_in_app",
                            detail = "$label||$sig",
                            message = "New card found: $label",
                            keep = true,
                            detectedIssuer = effIssuer,
                            detectedLast4 = hintLast4,
                        )
                    }
                }
                return done(
                    "not_in_wallet",
                    "Card $hintBank${hintLast4?.let { "•• $it " } ?: ""}not in wallet — skipped without parsing.",
                    "Card $hintBank${hintLast4?.let { "•• $it " } ?: ""}is not in your wallet.",
                    keep = false,
                )
            }
        }

        val parser = Parsers.resolve(card.issuer, text)
        val preferredAliases = runCatching {
            LocalLayoutHintStore(context).getHints(card.issuer).toAliasMap()
        }.getOrDefault(emptyMap())
        var effectiveText = text
        var parsed = Parsers.mergeWithEmailSummary(
            Parsers.parseWithRedesignFallback(card.issuer, text, received, pages, preferredAliases),
            emailSummary,
            text,
        )

        // Secondary hybrid recovery: if vector extraction had zero transactions despite positive due,
        // failed accounting math (including silent font-glyph swaps on image-bearing PDFs), or missed
        // core summary fields, run targeted offline OCR and pick the higher-scoring ensemble result.
        val imagePages = pages.filter { it.hasEmbeddedImages }.map { it.page }.toSet()
        val missingCriticalSummary = parsed.totalDuePaise == null ||
            parsed.minDuePaise == null ||
            parsed.dueDate == null ||
            parsed.statementDate == null ||
            parsed.creditLimitPaise == null
        val mathFailedWithTotals = !StatementEnsemble.isAccountingVerified(parsed) &&
            parsed.openingPaise != null &&
            parsed.totalDuePaise != null
        val needsTargetedOcr = imagePages.isNotEmpty() && (
            (!StatementEnsemble.isAccountingVerified(parsed) && parsed.lines.isEmpty() && (parsed.totalDuePaise ?: 0L) > 0L) ||
                mathFailedWithTotals ||
                missingCriticalSummary
            )
        if (needsTargetedOcr) {
            val targetPages = when {
                missingCriticalSummary && 1 in imagePages && parsed.lines.isNotEmpty() -> setOf(1)
                parsed.totalDuePaise != null && parsed.dueDate != null && !missingCriticalSummary && imagePages.any { it > 1 } ->
                    imagePages.filter { it > 1 }.toSet()
                else -> imagePages
            }
            val recovered = Pdf.recoverImagePagesWithOcr(
                context = context,
                bytes = mail.bytes,
                candidates = candidates,
                baseText = text,
                basePages = pages,
                pagesToOcr = targetPages,
                hasExplicitAttempt = extraPasswords.isNotEmpty(),
            )
            if (recovered != null) {
                val ocrParsed = Parsers.mergeWithEmailSummary(
                    Parsers.parseWithRedesignFallback(card.issuer, recovered.text, received, recovered.pages, preferredAliases),
                    emailSummary,
                    recovered.text,
                )
                val chosen = StatementEnsemble.selectBestAndMerge(
                    candidates = listOf("vector" to parsed, "hybrid_ocr" to ocrParsed),
                    limitPaise = parsed.creditLimitPaise ?: ocrParsed.creditLimitPaise,
                )
                if (chosen.source == "hybrid_ocr") {
                    effectiveText = recovered.text
                }
                parsed = chosen.statement
            }
        }

        val cardStatements = ledger.statementsOnce().filter { it.cardId == card.id }
        val dup = if (replaceExistingStatementId == null) {
            findDuplicateStatement(
                statements = cardStatements,
                fileHash = hash,
                cardId = card.id,
                statementEpochDay = parsed.statementDate?.toEpochDay(),
                totalDuePaise = parsed.totalDuePaise,
            )
        } else {
            null
        }
        if (dup != null) {
            val savedCopy = if (!com.devanandsb.ccmanager.data.StatementPdfStore.hasPdf(context, dup.id)) {
                com.devanandsb.ccmanager.data.StatementPdfStore.saveUnlocked(context, dup.id, mail.bytes, usedPassword)
            } else {
                false
            }
            val msg = if (savedCopy) {
                "This statement already exists. PDF saved for viewing."
            } else {
                "This statement already exists."
            }
            return done(
                "duplicate",
                msg,
                msg,
                keep = false,
            )
        }

        val ageDays = statementAgeDays(parsed, card)
        if (interactive && !allowOldStatement && ageDays != null && ageDays > OLD_STATEMENT_DAYS_THRESHOLD) {
            val stmtDate = parsed.statementDate ?: parsed.dueDate?.minusDays(card.dueOffsetDays.toLong())
            return done(
                outcome = "confirm_old_statement",
                detail = "Old statement ($ageDays days old).",
                message = if (stmtDate != null) {
                    "This is an old statement from ${Dates.long(stmtDate)} ($ageDays days old). Do you want to proceed?"
                } else {
                    "This is an old statement ($ageDays days old). Do you want to proceed?"
                },
                keep = true,
                matchedCardId = card.id,
                matchedCardName = "${card.nickname} (•• ${card.last4})",
                detectedIssuer = card.issuer,
                detectedLast4 = card.last4,
                statementEpochDay = stmtDate?.toEpochDay(),
                ageDays = ageDays,
            )
        }

        val saved = ledger.importStatement(
            card, parsed, java.time.Instant.ofEpochMilli(mail.receivedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay(),
            mail.msgId, hash, parser.name, effectiveText, replaceExistingId = replaceExistingStatementId,
        )
        com.devanandsb.ccmanager.data.StatementPdfStore.saveUnlocked(context, saved.id, mail.bytes, usedPassword)

        ledger.syncCardsWithLatestStatements(listOf(card.id))
        val ok = saved.status == Ledger.STATUS_OK
        if (notifyImmediately) {
            val newestStoredDay = ledger.latestStatementEpochDayFor(card.id)
            val dueDate = saved.dueEpochDay?.let { LocalDate.ofEpochDay(it) }
            val isLatest = newestStoredDay == null || saved.statementEpochDay >= newestStoredDay
            val isCurrentOrUpcoming = dueDate == null || !dueDate.isBefore(LocalDate.now().minusDays(1))
            if (isLatest && isCurrentOrUpcoming) {
                Reminders.suppressTodayDuplicate(context, card, saved.dueEpochDay)
                Notifications.showStatement(context, card, saved)
            }
        }
        val detailMsg = if (ok) "${parsed.lines.size} lines" else saved.note
        val targetMsg = when {
            reassignedFromName != null && ok ->
                "Matched ${card.nickname} (•• ${card.last4}) instead of $reassignedFromName — assigned automatically."
            reassignedFromName != null ->
                "Assigned to ${card.nickname} (•• ${card.last4}), check details."
            ok -> "Imported to ${card.nickname} (•• ${card.last4})."
            else -> "Imported to ${card.nickname} (•• ${card.last4}), check details."
        }
        val outcome = Outcome(
            code = if (ok) "imported" else "needs_review",
            message = targetMsg,
            statementId = saved.id,
            key = mail.key,
            matchedCardId = card.id,
            matchedCardName = card.nickname,
        )
        ledger.log(ImportLog(mail.key, mail.msgId, mail.subject, mail.from, mail.receivedAt, outcome.code, detailMsg, saved.id))
        ledger.dropPdf(mail.key)
        sessionPasswords.remove(mail.key)
        sessionSavePassword.remove(mail.key)
        return ProcessResult(outcome, card, saved)
    }

    internal const val OLD_STATEMENT_DAYS_THRESHOLD = 30L

    /**
     * Normalizes a card number input or last-4 value into strictly 4 digits.
     * For full card numbers (12-19 digits, e.g. 16-digit Visa/MC/RuPay or 15-digit Amex),
     * returns only the last 4 digits.
     */
    internal fun normalizeCardLast4(raw: String?): String? {
        val digits = raw?.filter(Char::isDigit) ?: return null
        return when {
            digits.length == 4 -> digits
            digits.length in 12..19 -> digits.takeLast(4)
            else -> null
        }
    }

    /**
     * Extracts the last 4 digits from the EditScreen card input state.
     * - In Last 4 only mode, accepts exactly 4 digits from [last4].
     * - In Full number mode, takes only the last 4 digits when a full card number is entered (12-19 digits),
     *   falls back to [last4] only when [number] is blank (existing card with encrypted number), and returns
     *   null when the user has typed an incomplete card number.
     */
    internal fun extractLast4FromCardInput(number: String, last4: String, manualLast4Mode: Boolean): String? {
        if (manualLast4Mode) return last4.filter(Char::isDigit).takeIf { it.length == 4 }
        val numDigits = number.filter(Char::isDigit)
        return when {
            numDigits.length in 12..19 -> numDigits.takeLast(4)
            numDigits.isEmpty() -> last4.filter(Char::isDigit).takeIf { it.length == 4 }
            else -> null
        }
    }

    /**
     * Strictly verifies that the bank name, last 4 digits, AND card variant (when both the PDF
     * and the card nickname identify a specific variant) match [expectedIssuer] and [expectedLast4].
     * Fails closed when bank or last 4 cannot be verified.
     */
    internal fun verifyStatementMatchesExpected(
        expectedIssuer: String,
        expectedLast4: String,
        pdfIssuer: String?,
        senderIssuer: String?,
        candidateLast4s: List<String>,
        text: String,
        expectedNickname: String? = null,
    ): Boolean {
        val normExpectedIssuer = Issuers.canonical(expectedIssuer) ?: return false
        val cleanExpectedLast4 = normalizeCardLast4(expectedLast4) ?: return false

        val effIssuer = Issuers.canonical(pdfIssuer ?: senderIssuer) ?: return false
        if (!Issuers.matchesWithCobrand(normExpectedIssuer, effIssuer, text)) {
            return false
        }
        val last4Ok = if (candidateLast4s.isNotEmpty()) {
            cleanExpectedLast4 in candidateLast4s
        } else {
            val headerText = text.lines().take(35).joinToString("\n")
            Regex("(?<!\\d)${Regex.escape(cleanExpectedLast4)}(?!\\d)").containsMatchIn(headerText)
        }
        if (!last4Ok) return false
        if (!expectedNickname.isNullOrBlank()) {
            val pdfVariant = detectProductVariant(effIssuer, text)
            val cardVariant = detectVariantFromNickname(normExpectedIssuer, expectedNickname)
            if (pdfVariant != null && cardVariant != null && !variantMatchesName(pdfVariant, cardVariant)) {
                return false
            }
        }
        return true
    }

    /** Verifies whether the parsed PDF issuer & last-4 BOTH strictly belong to [card]. */
    internal fun verifyStatementBelongsToCard(
        card: Card,
        pdfIssuer: String?,
        senderIssuer: String?,
        candidateLast4s: List<String>,
        text: String,
    ): Boolean = verifyStatementMatchesExpected(
        expectedIssuer = card.issuer,
        expectedLast4 = card.last4,
        pdfIssuer = pdfIssuer,
        senderIssuer = senderIssuer,
        candidateLast4s = candidateLast4s,
        text = text,
    )

    /** Finds an existing statement duplicate by file hash OR matching card, statement date, and total due. */
    internal fun findDuplicateStatement(
        statements: List<Statement>,
        fileHash: String,
        cardId: Long?,
        statementEpochDay: Long?,
        totalDuePaise: Long?,
    ): Statement? {
        statements.firstOrNull { it.fileHash == fileHash }?.let { return it }
        if (cardId != null && statementEpochDay != null) {
            statements.firstOrNull { s ->
                s.cardId == cardId &&
                    s.statementEpochDay == statementEpochDay &&
                    (totalDuePaise == null || s.totalDuePaise == null || s.totalDuePaise == totalDuePaise)
            }?.let { return it }
        }
        return null
    }

    /** Returns how many days old the statement is relative to [today], or null if its date couldn't be read. */
    internal fun statementAgeDays(parsed: ParsedStatement, card: Card? = null, today: LocalDate = LocalDate.now()): Long? {
        val stmtDate = parsed.statementDate
            ?: parsed.dueDate?.minusDays((card?.dueOffsetDays ?: 20).toLong())
            ?: return null
        return ChronoUnit.DAYS.between(stmtDate, today)
    }

    internal fun isOldStatement(parsed: ParsedStatement, card: Card? = null, today: LocalDate = LocalDate.now()): Boolean {
        val age = statementAgeDays(parsed, card, today) ?: return false
        return age > OLD_STATEMENT_DAYS_THRESHOLD
    }

    private val NON_PAN_LINE_RX = Regex(
        "\\b(?:arn|utr|ref(?:erence)?\\s*(?:no\\.?|id|#)?|txn\\s*id|transaction\\s*id|invoice|order\\s*id|gstin|ifsc|micr|neft|rtgs|imps|savings\\s*(?:a/c|account)|bank\\s*a/c|virtual\\s*(?:a/c|account)|loan\\s*(?:a/c|no|account)|customer\\s*id|cif|crn|ckyc|folio|policy|mobile|phone|helpline|toll[- ]?free)\\b",
        RegexOption.IGNORE_CASE,
    )

    internal fun extractCardNumberFromText(text: String): String? {
        // Explicit card-number lines only (never bare "account no." or transaction ARN/UTR/ref numbers).
        val labeledRx = Regex(
            "(?:primary\\s+card|credit\\s*card|card)\\s*(?:no\\.?|number|#)\\s*[:\\-]?\\s*(\\d[\\d\\s\\-.]{12,24}\\d)",
            RegexOption.IGNORE_CASE,
        )
        for (rawLine in text.lines()) {
            val line = Text.collapseFauxBold(rawLine.replace('\u00A0', ' ').replace(Regex("[ \t]+"), " ").trim())
            if (line.isEmpty() || NON_PAN_LINE_RX.containsMatchIn(line)) continue
            for (m in labeledRx.findAll(line)) {
                val digits = m.groupValues[1].filter(Char::isDigit)
                if (digits.length in 14..19 && CardNumbers.luhnValid(digits) && CardNumbers.detectNetwork(digits) != null) {
                    return digits
                }
            }
        }

        // Only accept unlabeled numbers if they pass BOTH Luhn and known network prefix,
        // and never sit on a transaction/reference/account/phone line or in a T&C footer.
        val headerLines = text.lines().take(50)
        for (rawLine in headerLines) {
            val line = Text.collapseFauxBold(rawLine.replace('\u00A0', ' ').replace(Regex("[ \t]+"), " ").trim())
            if (line.isEmpty() || NON_PAN_LINE_RX.containsMatchIn(line)) continue
            val scanned = CardText.parse(line).number
            if (!scanned.isNullOrBlank() && CardNumbers.luhnValid(scanned) && CardNumbers.detectNetwork(scanned) != null) {
                return scanned
            }
        }
        return null
    }

    internal fun extractExpiryFromText(text: String): String? {
        CardText.parse(text).expiry?.let { return it }
        val labeledRx = Regex("\\b(?:expir(?:y|es)?|exp\\.?|valid\\s*thru|good\\s*thru|valid\\s*to)\\s*[:\\-]?\\s*(0[1-9]|1[0-2])\\s*[/\\-.]\\s*(\\d{2}|20\\d{2})\\b", RegexOption.IGNORE_CASE)
        labeledRx.find(text)?.let { m ->
            val mm = m.groupValues[1]
            val yy = m.groupValues[2].takeLast(2)
            return "$mm/$yy"
        }
        return null
    }

    internal fun extractCvvFromText(text: String): String? {
        // Never match bare "CID" (means Customer ID on many Indian bank statements).
        val patterns = listOf(
            Regex("\\b(?:CVV2?|CVC2?|CVN|Security\\s*Code|Card\\s*Verification\\s*(?:Value|Code)?)\\s*[:\\-]?\\s*(\\d{3,4})\\b", RegexOption.IGNORE_CASE),
        )
        for (rx in patterns) {
            val match = rx.find(text)
            if (match != null) {
                val code = match.groupValues[1]
                if (code.length in 3..4) return code
            }
        }
        return null
    }

    /** Extracts bank, last4, network, product name, limit, billing/due dates and pending due from a PDF. */
    internal fun extractCardPrefill(
        text: String,
        pages: List<PageLayout> = emptyList(),
        detectedIssuer: String? = Issuers.detect(text),
        candidateLast4s: List<String> = Text.allLast4s(text),
        received: LocalDate? = null,
        emailSummary: EmailSummary? = null,
        preferredAliases: Map<String, String> = emptyMap(),
    ): CardPrefillData {
        val initialIssuer = Issuers.canonical(detectedIssuer) ?: "Other"
        val parser = Parsers.resolve(initialIssuer, text)
        val issuer = if (initialIssuer != "Other") initialIssuer else when (parser.name) {
            "hdfc" -> "HDFC Bank"
            "icici" -> "ICICI Bank"
            "sbi" -> "SBI Card"
            "axis" -> "Axis Bank"
            "kotak" -> "Kotak"
            "idfc" -> "IDFC FIRST"
            "amex" -> "Amex"
            "au" -> "AU Bank"
            "yes" -> "Yes Bank"
            "indusind" -> "IndusInd"
            "rbl" -> "RBL Bank"
            "federal" -> "Federal Bank"
            "csb" -> "CSB Bank"
            "hsbc" -> "HSBC"
            "sc" -> "Standard Chartered"
            "bob" -> "BOB Card"
            "onecard" -> "OneCard"
            "slice" -> "Slice"
            "unity" -> "Unity Bank (Roar)"
            else -> Issuers.discoverUnknownIssuer(text) ?: "Other"
        }
        val parsed = Parsers.mergeWithEmailSummary(
            Parsers.parseWithRedesignFallback(initialIssuer, text, received, pages, preferredAliases),
            emailSummary,
            text,
        )
        val recoveredLimitPaise = parsed.creditLimitPaise?.takeIf { it >= 100_000L }
            ?: recoverCreditLimitFromSummaryEngines(
                text = text,
                pages = pages,
                totalDuePaise = parsed.totalDuePaise,
                preferredAliases = preferredAliases,
            )
        val cardNumber = extractCardNumberFromText(text)
        val parsedLast4 = parsed.last4?.filter(Char::isDigit)?.takeIf { it.length == 4 }
        val verifiedCardLast4 = cardNumber?.takeLast(4)?.takeIf { candidateLast4s.isEmpty() || it in candidateLast4s }
        val last4 = verifiedCardLast4 ?: parsedLast4 ?: candidateLast4s.firstOrNull()
        val safeCardNumber = if (cardNumber != null && cardNumber.takeLast(4) == last4) cardNumber else null
        val expiry = extractExpiryFromText(text)
        val cvv = extractCvvFromText(text)
        val network = safeCardNumber?.let { CardNumbers.detectNetwork(it) } ?: detectNetworkFromText(issuer, text)
        val variant = detectProductVariant(issuer, text)
        val nickname = when {
            variant == null -> if (issuer == "Other") null else "$issuer Credit Card"
            issuer == "Other" -> variant
            variant.contains(issuer.substringBefore(' '), ignoreCase = true) -> variant
            else -> "$issuer $variant"
        }
        val stmtDay = parsed.statementDate?.toEpochDay()
        val dueDay = parsed.dueDate?.toEpochDay()
        val gap = if (parsed.statementDate != null && parsed.dueDate != null) {
            ChronoUnit.DAYS.between(parsed.statementDate, parsed.dueDate).toInt().takeIf { it in 0..60 }
        } else null
        return CardPrefillData(
            issuer = issuer,
            last4 = last4,
            cardNumber = safeCardNumber,
            expiry = expiry,
            cvv = cvv,
            network = network,
            nickname = nickname,
            limitPaise = recoveredLimitPaise,
            statementEpochDay = stmtDay,
            dueEpochDay = dueDay,
            dueOffsetDays = gap,
            totalDuePaise = parsed.totalDuePaise?.coerceAtLeast(0L),
        )
    }

    /**
     * Secondary credit-limit recovery for Add Card prefill: runs the CV/table-aware
     * [com.devanandsb.ccmanager.statementparser.data.parser.SummaryAndMathVerifier] across ALL
     * non-illustration pages (catching multi-page limits like Page 2 / Page 10 Limit Details) and
     * falls back to [Text.creditLimit] when the primary parser missed the credit limit.
     */
    private fun recoverCreditLimitFromSummaryEngines(
        text: String,
        pages: List<PageLayout>,
        totalDuePaise: Long?,
        preferredAliases: Map<String, String>,
    ): Long? {
        val minSensible = 100_000L
        fun plausible(paise: Long?): Long? = paise?.takeIf {
            it >= minSensible && (totalDuePaise == null || totalDuePaise <= 0L || it >= totalDuePaise)
        }
        if (pages.isNotEmpty()) {
            val allBlocks = pages.flatMap { pg ->
                pg.spans.map { s ->
                    com.devanandsb.ccmanager.statementparser.domain.model.TextBlock(
                        text = s.text,
                        x = s.x.toInt(),
                        y = s.y.toInt(),
                        width = (s.endX - s.x).toInt().coerceAtLeast(1),
                        page = s.page,
                        boxId = s.boxId,
                        height = s.height.toInt(),
                        textColorRgb = s.textColorRgb,
                        bgColorRgb = s.bgColorRgb,
                        isBold = s.isBold,
                        fontSizePt = s.fontSizePt,
                    )
                }
            }
            val allRows = com.devanandsb.ccmanager.statementparser.data.extractor.PdfBoxCoordinateExtractor
                .groupBlocksIntoRows(allBlocks)
            val p1Rows = allRows.filter { it.firstOrNull()?.page == 1 }
            val allTables = pages.flatMap { it.tables }
            val summary = com.devanandsb.ccmanager.statementparser.data.parser.SummaryAndMathVerifier()
                .extractSummary(p1Rows, text, allRows, allTables, preferredAliases)
            val summaryLimitPaise = summary.creditLimit?.let { bd ->
                runCatching { bd.movePointRight(2).longValueExact() }.getOrNull()
            }
            plausible(summaryLimitPaise)?.let { return it }
        }
        val lines = text.lines()
            .map { Text.collapseFauxBold(it.replace('\u00A0', ' ').replace(Regex("[ \t]+"), " ").trim()) }
            .filter { it.isNotEmpty() }
        return plausible(Text.creditLimit(lines, totalDue = totalDuePaise))
    }

    internal fun detectNetworkFromText(issuer: String, text: String): String? {
        if (Issuers.sameIssuer(issuer, "Amex")) return "Amex"

        // 1. Check embedded BINs or masked card numbers on header/non-prose lines
        val headerLines = text.lines()
            .map { Text.collapseFauxBold(it.replace('\u00A0', ' ').replace(Regex("[ \t]+"), " ").trim()) }
            .filter { it.isNotEmpty() }
            .take(40)
        val headerText = headerLines.joinToString("\n")
        val binPatterns = listOf(
            Regex("\\b(\\d{4})[ -](\\d{2})[Xx*•●\\s-]{2,}\\d{4}\\b"),
            Regex("\\b(\\d{4,6})[Xx*•●\\s-]{2,}\\d{4}\\b"),
            Regex("\\b(\\d{6})\\d{8,13}\\b"),
            Regex("\\b(\\d{4})\\s*[Xx*•●\\s-]{4,}\\s*\\d{4}\\b"),
        )
        for (pattern in binPatterns) {
            pattern.findAll(headerText).forEach { m ->
                val bin = if (m.groupValues.size > 2 && m.groupValues[2].isNotEmpty()) {
                    m.groupValues[1] + m.groupValues[2]
                } else {
                    m.groupValues[1]
                }
                val lineHasNonCard = NON_PAN_LINE_RX.containsMatchIn(
                    headerLines.firstOrNull { it.contains(m.value) }.orEmpty(),
                )
                if (!lineHasNonCard) {
                    CardNumbers.detectNetwork(bin)?.let { return it }
                }
            }
        }

        // 2. Check header lines (excluding payment-option / T&C prose lines) for explicit network names
        val cleanHeader = headerLines.filterNot { l ->
            val low = l.lowercase()
            low.contains("pay via") || low.contains("payment option") || low.contains("payment mode") ||
                low.contains("billdesk") || low.contains("other bank") || low.contains("terms and conditions")
        }.joinToString(" ").lowercase()

        fun matchNetworkKeyword(src: String): String? = when {
            Regex("\\b(?:rupay|rupay\\s+select|rupay\\s+platinum|upi\\s+credit|rupay\\s+credit)\\b").containsMatchIn(src) -> "RuPay"
            Regex("\\b(?:diners(?:\\s+club)?|dinersclub|diners\\s+black|diners\\s+privilege|diners\\s+premium)\\b").containsMatchIn(src) -> "Diners"
            Regex("\\b(?:american\\s+express|amex|centurion)\\b").containsMatchIn(src) -> "Amex"
            Regex("\\b(?:master\\s*card|mastercard|world\\s+mastercard|world\\s+elite)\\b").containsMatchIn(src) -> "Mastercard"
            Regex("\\b(?:visa|visa\\s+signature|visa\\s+platinum|visa\\s+infinite|visa\\s+classic|visa\\s+gold)\\b").containsMatchIn(src) -> "Visa"
            Regex("\\bdiscover(\\s+card)?\\b").containsMatchIn(src) -> "Discover"
            else -> null
        }
        matchNetworkKeyword(cleanHeader)?.let { return it }

        // 3. Product variant specific default network rules (checked against header first)
        return when {
            Regex("\\b(?:amazon\\s+pay|flipkart|axis\\s+ace)\\b").containsMatchIn(cleanHeader) -> "Visa"
            Regex("\\bscapia\\b").containsMatchIn(cleanHeader) && !cleanHeader.contains("axis") -> "Visa"
            Regex("\\b(?:swiggy|airtel)\\b").containsMatchIn(cleanHeader) -> "Mastercard"
            Regex("\\btata\\s+neu\\b").containsMatchIn(cleanHeader) -> if (cleanHeader.contains("rupay")) "RuPay" else "Visa"
            else -> null
        }
    }

    private fun variantPoolForIssuer(issuer: String): List<Pair<String, List<String>>> {
        val can = Issuers.canonical(issuer) ?: issuer
        return PRODUCT_VARIANTS_BY_ISSUER[can] ?: GENERIC_PRODUCT_VARIANTS
    }

    private fun variantKeywordMatches(src: String, kw: String): Boolean =
        Regex("(?<![a-z0-9])${Regex.escape(kw)}(?![a-z0-9+])").containsMatchIn(src)

    private fun detectProductVariant(issuer: String, text: String): String? {
        val header = text.lines().take(30).joinToString(" ").lowercase()
        val variants = variantPoolForIssuer(issuer)
        return variants.firstOrNull { (_, keywords) ->
            keywords.any { kw -> variantKeywordMatches(header, kw) }
        }?.first
    }

    /**
     * Globally unique cobrand/fintech product names ONLY used as a fallback when an issuer
     * doesn't have its own scoped list in [PRODUCT_VARIANTS_BY_ISSUER].
     * Never include single common words like "ace", "cashback", "coral", "prime", "select",
     * or "freedom" here — they cause cross-bank false positives (e.g. ICICI Amazon Pay -> ACE).
     */
    private val GENERIC_PRODUCT_VARIANTS = listOf(
        "Scapia" to listOf("scapia"),
        "superCard Pro" to listOf("supercard pro", "supercard", "super.money"),
        "Kiwi Klick" to listOf("kiwi klick", "klick"),
        "KOSMO" to listOf("kosmo"),
        "Jupiter Edge+" to listOf("jupiter edge", "edge+"),
        "ixigo" to listOf("ixigo"),
        "Kotak811" to listOf("kotak811", "kotak 811"),
        "Roarbank" to listOf("roarbank", "roar bank"),
        "OneCard Unbound" to listOf("onecard unbound"),
        "OneCard" to listOf("onecard", "one card"),
    )

    private val PRODUCT_VARIANTS_BY_ISSUER = mapOf(
        "HDFC Bank" to listOf(
            "Regalia Gold" to listOf("regalia gold"),
            "Regalia" to listOf("regalia"),
            "Infinia" to listOf("infinia"),
            "Millennia" to listOf("millennia"),
            "Diners Club Black" to listOf("diners club black", "diners black"),
            "Diners Club Privilege" to listOf("diners club privilege", "diners privilege"),
            "Pixel Times" to listOf("pixel times"),
            "Pixel Play" to listOf("pixel play"),
            "Pixel Go" to listOf("pixel go"),
            "Tata Neu Infinity" to listOf("tata neu infinity", "neu infinity"),
            "Tata Neu Plus" to listOf("tata neu plus", "neu plus"),
            "Swiggy" to listOf("swiggy"),
            "MoneyBack+" to listOf("moneyback+", "moneyback"),
            "IndianOil" to listOf("indianoil", "indian oil"),
            "Marriott Bonvoy" to listOf("marriott", "bonvoy"),
            "Freedom" to listOf("freedom"),
            "Biz Black" to listOf("biz black"),
            "Biz Power" to listOf("biz power"),
        ),
        "ICICI Bank" to listOf(
            "Amazon Pay" to listOf("amazon pay"),
            "Sapphiro" to listOf("sapphiro"),
            "Rubyx" to listOf("rubyx"),
            "Coral" to listOf("coral"),
            "Emeralde" to listOf("emeralde"),
            "MakeMyTrip" to listOf("makemytrip"),
            "HPCL Super Saver" to listOf("hpcl", "super saver"),
            "Platinum" to listOf("platinum"),
        ),
        "SBI Card" to listOf(
            "SimplyCLICK" to listOf("simplyclick", "simply click"),
            "SimplySAVE" to listOf("simplysave", "simply save"),
            "Cashback" to listOf("cashback"),
            "BPCL Octane" to listOf("octane", "bpcl"),
            "IRCTC" to listOf("irctc"),
            "Aurum" to listOf("aurum"),
            "Elite" to listOf("elite"),
            "Prime" to listOf("prime"),
            "Pulse" to listOf("pulse"),
        ),
        "Axis Bank" to listOf(
            "Scapia" to listOf("scapia"),
            "Magnus" to listOf("magnus"),
            "Atlas" to listOf("atlas"),
            "Airtel" to listOf("airtel"),
            "Flipkart" to listOf("flipkart"),
            "Select" to listOf("select"),
            "Privilege" to listOf("privilege"),
            "Reserve" to listOf("reserve"),
            "ACE" to listOf("ace"),
            "Neo" to listOf("neo"),
        ),
        "Amex" to listOf(
            "Platinum Travel" to listOf("platinum travel"),
            "Membership Rewards" to listOf("membership rewards", "mrcc"),
            "Platinum Charge" to listOf("platinum charge"),
            "Platinum Reserve" to listOf("platinum reserve"),
            "Gold Charge" to listOf("gold card", "gold charge"),
            "SmartEarn" to listOf("smartearn", "smart earn"),
        ),
        "AU Bank" to listOf(
            "ixigo" to listOf("ixigo"),
            "Zenith+" to listOf("zenith+", "zenith plus"),
            "Zenith" to listOf("zenith"),
            "LIT" to listOf("lit credit card"),
            "Altura" to listOf("altura"),
        ),
        "Federal Bank" to listOf(
            "Scapia" to listOf("scapia"),
        ),
        "CSB Bank" to listOf(
            "Jupiter Edge+" to listOf("jupiter edge+", "jupiter edge plus", "jupiter edge", "edge+", "edge plus", "csb edge"),
        ),
        "Kotak" to listOf(
            "Kotak811" to listOf("kotak811", "kotak 811"),
            "Zenith+" to listOf("zenith+", "zenith plus"),
            "Zenith" to listOf("zenith"),
        ),
        "Unity Bank (Roar)" to listOf(
            "Roarbank" to listOf("roarbank", "roar bank"),
        ),
        "Slice" to listOf(
            "Slice" to listOf("slice"),
        ),
        "OneCard" to listOf(
            "OneCard Unbound" to listOf("onecard unbound"),
            "OneCard" to listOf("onecard", "one card"),
        ),
    )

    /** Normalized signature for suppressing declined new-card discoveries across future months. */
    internal fun discoveredCardKey(issuer: String?, last4: String?, variant: String?): String {
        val can = (issuer?.let { Issuers.canonical(it) } ?: issuer.orEmpty()).trim().lowercase()
        val l4 = last4.orEmpty().filter(Char::isDigit).takeLast(4)
        val v = variant.orEmpty().trim().lowercase()
        return "$can|$l4|$v"
    }

    internal fun isDiscoveredCardIgnored(
        ignored: Set<String>,
        issuer: String?,
        last4: String?,
        variant: String?,
    ): Boolean {
        if (ignored.isEmpty()) return false
        val exact = discoveredCardKey(issuer, last4, variant)
        val base = discoveredCardKey(issuer, last4, null)
        return exact in ignored || base in ignored
    }

    private fun detectVariantFromNickname(issuer: String, nickname: String): String? {
        val low = nickname.lowercase()
        val variants = variantPoolForIssuer(issuer)
        return variants.firstOrNull { (_, keywords) ->
            keywords.any { kw -> variantKeywordMatches(low, kw) }
        }?.first
    }

    private fun variantMatchesName(a: String, b: String): Boolean {
        val na = a.lowercase().replace(Regex("[^a-z0-9+]"), "")
        val nb = b.lowercase().replace(Regex("[^a-z0-9+]"), "")
        return na == nb
    }

    /**
     * Strictly matches a PDF statement to an active credit card in the wallet by:
     * 1. Bank name (including cobrand rules),
     * 2. Last 4 digits, AND
     * 3. Card variant (disambiguates multiple cards from the same bank sharing identical last 4 digits,
     *    and rejects allocation when the PDF explicitly names a different variant than the card).
     */
    internal fun matchWalletCardStrict(
        walletCards: List<Card>,
        pdfIssuer: String?,
        senderIssuer: String?,
        candidateLast4s: List<String>,
        text: String,
        rememberedCard: Card? = null,
    ): Card? {
        if (walletCards.isEmpty()) return null
        val detectedIssuer = pdfIssuer ?: senderIssuer
        var pool = if (detectedIssuer != null) {
            walletCards.filter { Issuers.matchesWithCobrand(it.issuer, detectedIssuer, text) }
        } else {
            walletCards
        }
        // If pdfIssuer and senderIssuer disagree (e.g. a secondary bank name appeared inside the PDF),
        // also check senderIssuer if the wallet has a card from senderIssuer whose last4 matches the PDF.
        if (pool.isEmpty() && senderIssuer != null && pdfIssuer != null && !Issuers.sameIssuer(senderIssuer, pdfIssuer)) {
            val senderPool = walletCards.filter { Issuers.matchesWithCobrand(it.issuer, senderIssuer, text) }
            val senderMatchesLast4 = candidateLast4s.isNotEmpty() && senderPool.any { it.last4 in candidateLast4s }
            if (senderMatchesLast4) pool = senderPool
        }
        // If bank name is unknown or no wallet card matches that bank, reject immediately.
        if (detectedIssuer == null || pool.isEmpty()) return null

        val headerText = text.lines().take(35).joinToString("\n")
        val pdfVariant = detectProductVariant(Issuers.canonical(detectedIssuer) ?: detectedIssuer, text)

        fun disambiguateByVariant(candidates: List<Card>): Card? {
            if (candidates.isEmpty()) return null
            if (candidates.size == 1) {
                val only = candidates[0]
                val cardVariant = detectVariantFromNickname(Issuers.canonical(only.issuer) ?: only.issuer, only.nickname)
                if (pdfVariant != null && cardVariant != null && !variantMatchesName(pdfVariant, cardVariant)) {
                    return null
                }
                return only
            }
            // Multiple cards share the same bank + last4 -> match card variant!
            if (pdfVariant != null) {
                val byVariant = candidates.filter { c ->
                    val cv = detectVariantFromNickname(Issuers.canonical(c.issuer) ?: c.issuer, c.nickname)
                    cv != null && variantMatchesName(pdfVariant, cv)
                }
                if (byVariant.size == 1) return byVariant[0]
                if (byVariant.size > 1) {
                    if (rememberedCard != null && byVariant.any { it.id == rememberedCard.id }) return rememberedCard
                }
            }
            // Secondary tie-breaker: check distinctive nickname words against header text.
            val lowHeader = headerText.lowercase()
            val byNick = candidates.filter { c ->
                val issuerTokens = c.issuer.lowercase().split(' ').toSet()
                val distinctWords = c.nickname.lowercase()
                    .split(Regex("[^a-z0-9+]+"))
                    .filter { it.length >= 3 && it !in issuerTokens && it !in setOf("card", "credit", "bank", "metal", "plus") }
                distinctWords.isNotEmpty() && distinctWords.all { w ->
                    Regex("\\b${Regex.escape(w)}\\b").containsMatchIn(lowHeader)
                }
            }
            if (byNick.size == 1) return byNick[0]
            if (rememberedCard != null && candidates.any { it.id == rememberedCard.id }) return rememberedCard
            return null
        }

        if (candidateLast4s.isNotEmpty()) {
            val allMatching = pool.filter { it.last4 in candidateLast4s }.distinctBy { it.id }
            if (allMatching.isEmpty()) return null
            if (allMatching.size == 1) return disambiguateByVariant(allMatching)
            // Group by last4 first when multiple distinct last4s appear on the statement (e.g. primary vs add-on)
            val headerLast4s = Text.allLast4s(headerText)
            val headerMatching = allMatching.filter { it.last4 in headerLast4s }
            val activeSet = if (headerMatching.isNotEmpty()) headerMatching else allMatching
            return disambiguateByVariant(activeSet)
        }

        // Only when the PDF exposes zero masked last-4 patterns do we inspect standalone digits in the header.
        val headerMentions = pool.filter { c -> Regex("(?<!\\d)${c.last4}(?!\\d)").containsMatchIn(headerText) }
        return disambiguateByVariant(headerMentions)
    }
}
