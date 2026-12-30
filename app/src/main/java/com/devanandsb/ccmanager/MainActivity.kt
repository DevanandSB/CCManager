package com.devanandsb.ccmanager

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument

import com.devanandsb.ccmanager.ingest.StatementSync
import com.devanandsb.ccmanager.reminders.Notifications
import com.devanandsb.ccmanager.security.Auth
import com.devanandsb.ccmanager.security.DeviceSecurity
import com.devanandsb.ccmanager.security.DeviceSecurityProfile
import com.devanandsb.ccmanager.security.SecurityGuard
import com.devanandsb.ccmanager.statementparser.presentation.StatementParserScreen
import com.devanandsb.ccmanager.ui.Appearance
import com.devanandsb.ccmanager.ui.ArchivedScreen
import com.devanandsb.ccmanager.ui.BillRemindersScreen
import com.devanandsb.ccmanager.ui.CardSavingController
import com.devanandsb.ccmanager.ui.CardSavingOverlay
import com.devanandsb.ccmanager.ui.ConfirmDialog
import com.devanandsb.ccmanager.ui.LocalCardSaving
import com.devanandsb.ccmanager.ui.MailScreen
import com.devanandsb.ccmanager.ui.PasswordsScreen
import com.devanandsb.ccmanager.ui.StatementScreen
import com.devanandsb.ccmanager.ui.LocalAllowScreenshots
import com.devanandsb.ccmanager.ui.LocalLocked
import com.devanandsb.ccmanager.ui.LocalNavAnimatedScope
import com.devanandsb.ccmanager.ui.LocalOwnerName
import com.devanandsb.ccmanager.ui.LocalPersonalizeOwner
import com.devanandsb.ccmanager.ui.LocalReplaySplash
import com.devanandsb.ccmanager.ui.LocalSharedTransitionScope
import com.devanandsb.ccmanager.ui.LocalStatementLoading
import com.devanandsb.ccmanager.ui.OwnerResolution
import com.devanandsb.ccmanager.ui.PersonalizeOwnerSheet
import com.devanandsb.ccmanager.ui.PhoneCallScamWarningDialog
import com.devanandsb.ccmanager.ui.resolveMobileOwnerName
import com.devanandsb.ccmanager.ui.resolveMobileOwnerNameAsync
import com.devanandsb.ccmanager.ui.setCustomOwnerOverride
import com.devanandsb.ccmanager.ui.DetailScreen
import com.devanandsb.ccmanager.ui.CardsTheme
import com.devanandsb.ccmanager.ui.EditScreen
import com.devanandsb.ccmanager.ui.FIXABLE
import com.devanandsb.ccmanager.ui.importUri
import com.devanandsb.ccmanager.ui.rememberPdfImporterForCard
import com.devanandsb.ccmanager.ui.HomeScreen
import com.devanandsb.ccmanager.ui.LockScreen
import com.devanandsb.ccmanager.ui.OnboardingExit
import com.devanandsb.ccmanager.ui.OnboardingScreen
import com.devanandsb.ccmanager.ui.SettingsScreen
import com.devanandsb.ccmanager.ui.SplashOverlay
import com.devanandsb.ccmanager.ui.StatementLoadingController
import com.devanandsb.ccmanager.ui.StatementParsingOverlay
import com.devanandsb.ccmanager.ui.UploadUnlockStatementScreen
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private var locked by mutableStateOf(true)
    private var deviceSecure by mutableStateOf(true)
    private var completeDataLockdown by mutableStateOf(false)
    private var allowScreenshots by mutableStateOf(false)
    private var isInPhoneCall by mutableStateOf(false)
    private var callWarningAckedForCurrentCall by mutableStateOf(false)
    private var securityProfile by mutableStateOf(DeviceSecurityProfile.previewDefault())
    private var pendingCard by mutableStateOf<Long?>(null)
    private var pendingCardUpload by mutableStateOf(false)
    private var pendingStatement by mutableStateOf<Long?>(null)
    private var pendingImport by mutableStateOf<android.net.Uri?>(null)
    private var fixKey by mutableStateOf<String?>(null)
    private var pendingAdd by mutableStateOf<String?>(null) // from a shortcut: SHORTCUT_ADD, "scan" or "tap"
    private var backgroundedAt = 0L
    private var pickingAccount = false
    private var pickingAccountAt = 0L

    companion object {
        const val ACTION_ADD_CARD = "com.devanandsb.ccmanager.action.ADD_CARD"
        const val ACTION_SCAN_CARD = "com.devanandsb.ccmanager.action.SCAN_CARD"
        const val ACTION_TAP_CARD = "com.devanandsb.ccmanager.action.TAP_CARD"
        private const val SHORTCUT_ADD = "add"
    }

    private fun refreshCallState() {
        val active = SecurityGuard.isInActivePhoneCall(this)
        if (!active) {
            callWarningAckedForCurrentCall = false
        }
        isInPhoneCall = active
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val app = CardsApp.from(this)
        allowScreenshots = app.prefs.allowScreenshots
        // Block or allow screenshots and recents preview based on user preference (blocked by default).
        SecurityGuard.enforceScreenProtection(this, allowScreenshots)

        Appearance.paletteId = app.prefs.palette
        Appearance.mode = app.prefs.themeMode
        securityProfile = DeviceSecurity.inspect(this)
        deviceSecure = securityProfile.deviceLockEnabled
        completeDataLockdown = app.prefs.completeDataLockdown
        refreshCallState()
        // Nothing to protect before the first-run screens are done, so no lock on a fresh install.
        locked = deviceSecure && app.prefs.onboarded && app.prefs.appLockEnabled
        // Recreated (rotation, process death): the launch intent was already handled, don't open Add card again.
        handleIntent(intent, shortcuts = savedInstanceState == null)

        setContent {
            CardsTheme {
                val nav = rememberNavController()
                val scope = rememberCoroutineScope()
                val cards by app.repo.cards.collectAsStateWithLifecycle(initialValue = null)
                val everyCard by app.repo.everyCard.collectAsStateWithLifecycle(initialValue = emptyList())
                val archived by app.repo.archived.collectAsStateWithLifecycle(initialValue = emptyList())
                val payments by app.repo.payments.collectAsStateWithLifecycle(initialValue = emptyList())

                val ledger = app.repo.ledger
                val statements by ledger.statementSummaries.collectAsStateWithLifecycle(initialValue = emptyList())
                val txns by ledger.txns.collectAsStateWithLifecycle(initialValue = emptyList())
                val liveTxns = androidx.compose.runtime.remember(txns) { txns.filter { it.statementId == null } }
                val cardModels = androidx.compose.runtime.remember(everyCard) { everyCard.map { it.card } }
                val activeCardModels = androidx.compose.runtime.remember(cards) { cards.orEmpty().map { it.card } }
                val categories by ledger.categories.collectAsStateWithLifecycle(initialValue = emptyList())
                val mailAccounts by ledger.mailSources.collectAsStateWithLifecycle(initialValue = emptyList())
                val connectedMailAccounts = androidx.compose.runtime.remember(mailAccounts) {
                    mailAccounts.filter { it.passwordEnc != null && it.user.isNotBlank() }
                }
                var showSplash by rememberSaveable { mutableStateOf(true) }
                var onboarded by androidx.compose.runtime.remember { mutableStateOf(app.prefs.onboarded) }
                LaunchedEffect(everyCard) {
                    if (!onboarded && everyCard.isNotEmpty()) { app.prefs.onboarded = true; onboarded = true }
                }
                var ownerRefreshTick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
                var personalizeOwnerSheet by androidx.compose.runtime.remember { mutableStateOf(false) }
                val lifecycleOwner = LocalLifecycleOwner.current
                LaunchedEffect(allowScreenshots) {
                    SecurityGuard.enforceScreenProtection(this@MainActivity, allowScreenshots)
                }
                androidx.lifecycle.compose.LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    ownerRefreshTick++
                    completeDataLockdown = app.prefs.completeDataLockdown
                    allowScreenshots = app.prefs.allowScreenshots
                    SecurityGuard.enforceScreenProtection(this@MainActivity, allowScreenshots)
                    refreshCallState()
                }
                DisposableEffect(Unit) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val am = getSystemService(AudioManager::class.java)
                        val listener = AudioManager.OnModeChangedListener { refreshCallState() }
                        try { am?.addOnModeChangedListener(mainExecutor, listener) } catch (_: Exception) {}
                        onDispose { try { am?.removeOnModeChangedListener(listener) } catch (_: Exception) {} }
                    } else {
                        onDispose {}
                    }
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    LaunchedEffect(lifecycleOwner) {
                        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                            while (true) {
                                refreshCallState()
                                kotlinx.coroutines.delay(5000L)
                            }
                        }
                    }
                }
                var ownerState by androidx.compose.runtime.remember {
                    val hasCustom = com.devanandsb.ccmanager.ui.getCustomOwnerOverride(this@MainActivity) != null
                    mutableStateOf(
                        OwnerResolution(
                            resolveMobileOwnerName(this@MainActivity),
                            isPersonalized = hasCustom,
                            source = if (hasCustom) "Entered by you" else "Default greeting",
                        ),
                    )
                }
                LaunchedEffect(ownerRefreshTick) {
                    ownerState = resolveMobileOwnerNameAsync(this@MainActivity)
                }
                var onGmailPicked by androidx.compose.runtime.remember { mutableStateOf<((String) -> Unit)?>(null) }
                val accountPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
                    pickingAccount = false
                    val picked = res.data?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME)
                    val gmailCb = onGmailPicked
                    onGmailPicked = null
                    if (!picked.isNullOrBlank()) {
                        gmailCb?.invoke(picked)
                    }
                }
                val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                    ownerRefreshTick++
                }
                LaunchedEffect(locked, cards?.size) {
                    if (!locked && Build.VERSION.SDK_INT >= 33 && !cards.isNullOrEmpty() && !app.prefs.askedNotifications &&
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        app.prefs.askedNotifications = true
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                LaunchedEffect(locked, pendingCard) {
                    val id = pendingCard
                    if (!locked && id != null) {
                        val openUpload = pendingCardUpload
                        pendingCard = null
                        pendingCardUpload = false
                        nav.navigate(if (openUpload) "card/$id?upload=true" else "card/$id") { launchSingleTop = true }
                    }
                }
                val importLog by ledger.importLog.collectAsStateWithLifecycle(initialValue = emptyList())
                val sync by StatementSync.state.collectAsStateWithLifecycle()
                val runSync: () -> Unit = {
                    if (app.prefs.completeDataLockdown) {
                        android.widget.Toast.makeText(
                            this@MainActivity,
                            "Complete Data Lockdown is on. Turn it off in Settings to sync.",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    } else if (app.prefs.offlineOnlyMode) {
                        android.widget.Toast.makeText(
                            this@MainActivity,
                            "Offline-only mode is on. Turn it off in Settings to sync.",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    } else if (BuildConfig.OFFLINE_BUILD) {
                        android.widget.Toast.makeText(
                            this@MainActivity,
                            "Offline build: internet permission and email sync are removed.",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        app.scope.launch { StatementSync.run(app) }
                    }
                }
                val pickGoogleAccount: ((String) -> Unit) -> Unit = { cb ->
                    if (app.prefs.completeDataLockdown) {
                        android.widget.Toast.makeText(
                            this@MainActivity,
                            "Blocked by Complete Data Lockdown.",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        pickingAccount = true
                        pickingAccountAt = SystemClock.elapsedRealtime()
                        onGmailPicked = cb
                        @Suppress("DEPRECATION")
                        val intent = android.accounts.AccountManager.newChooseAccountIntent(
                            null, null, arrayOf("com.google"), null, null, null, null,
                        )
                        runCatching { accountPickerLauncher.launch(intent) }
                            .onFailure {
                                pickingAccount = false
                                onGmailPicked = null
                            }
                    }
                }
                val pendingKeys by ledger.pendingKeys.collectAsStateWithLifecycle(initialValue = emptyList())
                val needsYou = androidx.compose.runtime.remember(importLog, pendingKeys) {
                    if (pendingKeys.isEmpty() || importLog.isEmpty()) emptyList()
                    else {
                        val pendingSet = pendingKeys.toHashSet()
                        importLog.filter { it.outcome in FIXABLE && it.key in pendingSet }
                    }
                }

                var importPrompt by androidx.compose.runtime.remember { mutableStateOf<StatementSync.Outcome?>(null) }
                var pendingCardPrefill by androidx.compose.runtime.remember { mutableStateOf<StatementSync.CardPrefillData?>(null) }
                var pendingCardPrefillVersion by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
                var pendingImportKeyAfterAdd by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
                var pendingImportError by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
                var pendingImportErrorVersion by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
                var unlockRetryError by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
                // Use Activity scope so the completion fade-out timer survives navigating from Mail/Unlock to Statement.
                val statementLoading = androidx.compose.runtime.remember(scope) { StatementLoadingController(scope) }
                val cardSaving = androidx.compose.runtime.remember(scope) { CardSavingController(scope) }

                val uploadUnlockBaseRoute = "upload_unlock/{key}?cardId={cardId}&unmatched={unmatched}&prefillOnly={prefillOnly}&expectedIssuer={expectedIssuer}&expectedLast4={expectedLast4}"
                val navigateToUnlock: (String, Long?, Boolean, Boolean, String?, String?) -> Unit = { key, cid, needPick, prefillOnly, expIssuer, expLast4 ->
                    val encodedKey = android.net.Uri.encode(key)
                    val encodedIssuer = android.net.Uri.encode(expIssuer.orEmpty())
                    val encodedLast4 = android.net.Uri.encode(expLast4.orEmpty())
                    nav.navigate("upload_unlock/$encodedKey?cardId=${cid ?: 0L}&unmatched=$needPick&prefillOnly=$prefillOnly&expectedIssuer=$encodedIssuer&expectedLast4=$encodedLast4")
                }

                val handleImportOutcome: (StatementSync.Outcome, Long?, Boolean, String?, String?) -> Unit = { o, cid, fromUnlockScreen, expIssuer, expLast4 ->
                    when {
                        o.code == "prefill_ready" -> {
                            if (fromUnlockScreen) nav.popBackStack()
                            if (o.prefill != null) {
                                pendingImportError = null
                                pendingCardPrefill = o.prefill
                                pendingCardPrefillVersion++
                                pendingImportKeyAfterAdd = o.key.takeIf { it.isNotBlank() }
                            }
                        }
                        o.statementId != null -> {
                            pendingImportError = null
                            android.widget.Toast.makeText(this@MainActivity, o.message, android.widget.Toast.LENGTH_LONG).show()
                            if (fromUnlockScreen) {
                                nav.navigate("statement/${o.statementId}") {
                                    popUpTo(uploadUnlockBaseRoute) { inclusive = true }
                                }
                            } else {
                                nav.navigate("statement/${o.statementId}")
                            }
                        }
                        o.code == "duplicate" -> {
                            if (fromUnlockScreen) nav.popBackStack()
                            android.widget.Toast.makeText(this@MainActivity, o.message, android.widget.Toast.LENGTH_LONG).show()
                        }
                        o.code == "duplicate_reprocess" -> {
                            if (fromUnlockScreen) nav.popBackStack()
                            importPrompt = o
                        }
                        o.code in setOf("statement_mismatch", "not_statement_bank_doc", "not_valid_statement") -> {
                            pendingCardPrefill = null
                            pendingImportKeyAfterAdd = null
                            val currentRoute = nav.currentBackStackEntry?.destination?.route
                            val onEditScreen = currentRoute?.startsWith("edit") == true
                            if (onEditScreen) {
                                pendingImportError = o.message
                                pendingImportErrorVersion++
                            }
                            if (!fromUnlockScreen && !onEditScreen) {
                                android.widget.Toast.makeText(this@MainActivity, o.message, android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                        o.code == "confirm_card_match" || o.code == "card_not_in_app" || o.code == "confirm_old_statement" -> {
                            if (fromUnlockScreen) nav.popBackStack()
                            importPrompt = o
                        }
                        o.code in FIXABLE -> {
                            val needPick = o.code == "unmatched"
                            val currentRoute = nav.currentBackStackEntry?.destination?.route
                            val isAddCardPrefill = currentRoute == "edit/0" || currentRoute?.startsWith("edit/0?") == true
                            navigateToUnlock(o.key, cid, needPick, isAddCardPrefill, expIssuer, expLast4)
                        }
                        else -> {
                            android.widget.Toast.makeText(this@MainActivity, o.message, android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }

                // After a manual or shared import: open the statement, prompt confirmation, or open Upload & Unlock.
                val onImported: (StatementSync.Outcome, Long?) -> Unit = { o, cid ->
                    handleImportOutcome(o, cid, false, null, null)
                }
                val onImportedWithExpected: (StatementSync.Outcome, Long?, String?, String?) -> Unit = { o, cid, expIssuer, expLast4 ->
                    handleImportOutcome(o, cid, false, expIssuer, expLast4)
                }
                val onPrefillImported: (StatementSync.Outcome, Long?, String?, String?) -> Unit = { o, _, expIssuer, expLast4 ->
                    when (o.code) {
                        in FIXABLE -> navigateToUnlock(o.key, null, false, true, expIssuer, expLast4)
                        else -> handleImportOutcome(o, null, false, expIssuer, expLast4)
                    }
                }
                val onMailFixImported: (StatementSync.Outcome) -> Unit = { o ->
                    when {
                        o.code in FIXABLE -> {
                            android.widget.Toast.makeText(this@MainActivity, o.message, android.widget.Toast.LENGTH_LONG).show()
                            fixKey = o.key
                            nav.navigate("mail") { launchSingleTop = true }
                        }
                        else -> handleImportOutcome(o, null, false, null, null)
                    }
                }
                    androidx.compose.runtime.CompositionLocalProvider(
                    LocalReplaySplash provides { },
                    LocalOwnerName provides ownerState.name,
                    LocalPersonalizeOwner provides { personalizeOwnerSheet = true },
                    LocalStatementLoading provides statementLoading,
                    LocalCardSaving provides cardSaving,
                    LocalAllowScreenshots provides allowScreenshots,
                ) {
                val importPdfForCard = rememberPdfImporterForCard(onOutcome = onImported)
                val importPdfForCardWithExpected = com.devanandsb.ccmanager.ui.rememberPdfImporterWithExpected(onOutcome = onImportedWithExpected)
                val importPdfForNewCardPrefill = com.devanandsb.ccmanager.ui.rememberPdfImporterWithExpected(prefillOnly = true, onOutcome = onPrefillImported)
                LaunchedEffect(locked, pendingImport) {
                    val uri = pendingImport
                    if (!locked && uri != null) {
                        pendingImport = null
                        onImported(importUri(this@MainActivity, uri, scope, statementLoading), null)
                    }
                }

                // App shortcuts: open Add card right away, behind the lock if it's up (EditScreen waits for
                // unlock before it starts the camera or NFC).
                LaunchedEffect(pendingAdd) {
                    val start = pendingAdd ?: return@LaunchedEffect
                    pendingAdd = null
                    nav.navigate(if (start == SHORTCUT_ADD) "edit/0" else "edit/0?start=$start")
                }

                LaunchedEffect(locked, pendingStatement) {
                    val id = pendingStatement
                    if (!locked && id != null) {
                        pendingStatement = null
                        nav.navigate("statement/$id") { launchSingleTop = true }
                    }
                }
                Box(Modifier.fillMaxSize()) {
                    // Crisp 240ms emphasized decelerate parallax slide synced with SharedCard bounds.
                    // Avoids full-screen fadeIn/fadeOut offscreen layers during pop/push so tapping back
                    // and predictive back gestures stay locked to 60/120Hz with zero ghosting or jank.
                    val navSlide = androidx.compose.runtime.remember {
                        androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(
                            durationMillis = com.devanandsb.ccmanager.ui.NAV_TRANSITION_MS,
                            easing = com.devanandsb.ccmanager.ui.NavTransitionEasing,
                        )
                    }
                    // Linear 1:1 tracking for predictive back gestures so swiping slides cleanly
                    // without Navigation Compose's default scaleOut(0.7f) zoom-out effect.
                    val predictiveNavSlide = androidx.compose.runtime.remember {
                        androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(
                            durationMillis = com.devanandsb.ccmanager.ui.NAV_TRANSITION_MS,
                            easing = androidx.compose.animation.core.LinearEasing,
                        )
                    }
                    val popBack: () -> Unit = androidx.compose.runtime.remember(nav) {
                        {
                            if (nav.previousBackStackEntry != null) {
                                nav.popBackStack()
                            }
                        }
                    }
                    // While locked the screens stay composed (so navigation and screen state survive), but
                    // they're hidden from accessibility, and sheets/dialogs/menus keep out via LocalLocked.
                    androidx.compose.runtime.CompositionLocalProvider(LocalLocked provides locked) {
                    Box(Modifier.fillMaxSize().then(if (locked) Modifier.clearAndSetSemantics {} else Modifier)) {
                    // Lets a card face be the same element on Home and Detail (Modifier.sharedCard).
                    SharedTransitionLayout(Modifier.fillMaxSize()) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalSharedTransitionScope provides this@SharedTransitionLayout) {
                    NavHost(
                        nav, startDestination = "home",
                        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                        enterTransition = {
                            androidx.compose.animation.slideInHorizontally(navSlide) { it }
                        },
                        exitTransition = {
                            androidx.compose.animation.slideOutHorizontally(navSlide) { -it / 4 }
                        },
                        popEnterTransition = {
                            androidx.compose.animation.slideInHorizontally(navSlide) { -it / 4 }
                        },
                        popExitTransition = {
                            androidx.compose.animation.slideOutHorizontally(navSlide) { it }
                        },
                        predictivePopEnterTransition = {
                            androidx.compose.animation.slideInHorizontally(predictiveNavSlide) { -it / 4 }
                        },
                        predictivePopExitTransition = {
                            androidx.compose.animation.slideOutHorizontally(predictiveNavSlide) { it }
                        },
                    ) {
                        composable("home") {
                            androidx.compose.runtime.CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                                HomeScreen(
                                    cards = cards,
                                    deviceSecure = deviceSecure,
                                    completeDataLockdown = completeDataLockdown,
                                    securityProfile = securityProfile,
                                    onOpen = { nav.navigate("card/$it") },
                                    onAdd = { nav.navigate("edit/0") },
                                    onAddWith = { start ->
                                        if (start == "statement") importPdfForCard(null)
                                        else nav.navigate(start?.let { "edit/0?start=$it" } ?: "edit/0")
                                    },
                                    onEdit = { nav.navigate("edit/$it") },
                                    onSettings = { nav.navigate("settings") },
                                    onReorder = { order -> app.repo.updateCardOrder(order) },
                                    onFixLockedStatement = { key ->
                                        fixKey = key
                                        nav.navigate("mail")
                                    },
                                    onOpenDiscoveredCard = { key, _ ->
                                        navigateToUnlock(key, null, false, true, null, null)
                                    },
                                )
                            }
                        }
                        composable(
                            "card/{id}?upload={upload}",
                            arguments = listOf(
                                navArgument("id") { type = NavType.LongType },
                                navArgument("upload") { type = NavType.BoolType; defaultValue = false },
                            ),
                        ) { entry ->
                            val id = entry.arguments?.getLong("id") ?: 0L
                            val openUpload = entry.arguments?.getBoolean("upload") ?: false
                            androidx.compose.runtime.CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                            DetailScreen(
                                cw = everyCard.firstOrNull { it.card.id == id },
                                payments = payments,
                                repo = app.repo,
                                statements = statements,
                                openUpload = openUpload,
                                onOpenStatement = { nav.navigate("statement/$it") },
                                onImport = { importPdfForCard(id) },
                                onBack = popBack,
                                onEdit = { nav.navigate("edit/$id") },
                            )
                            }
                        }
                        composable("statement/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                            StatementScreen(
                                statementId = entry.arguments?.getLong("id") ?: 0L,
                                ledger = ledger,
                                repo = app.repo,
                                cards = everyCard,
                                categories = categories,
                                statements = statements,
                                payments = payments,
                                liveTxns = liveTxns,
                                onBack = popBack,
                                // Replace this statement rather than stacking: back still returns to where you came from.
                                onOpenStatement = { id -> nav.navigate("statement/$id") { popUpTo("statement/{id}") { inclusive = true } } },
                            )
                        }
                        composable(
                            uploadUnlockBaseRoute,
                            arguments = listOf(
                                navArgument("key") { type = NavType.StringType },
                                navArgument("cardId") { type = NavType.LongType; defaultValue = 0L },
                                navArgument("unmatched") { type = NavType.BoolType; defaultValue = false },
                                navArgument("prefillOnly") { type = NavType.BoolType; defaultValue = false },
                                navArgument("expectedIssuer") { type = NavType.StringType; defaultValue = "" },
                                navArgument("expectedLast4") { type = NavType.StringType; defaultValue = "" },
                            ),
                        ) { entry ->
                            val key = entry.arguments?.getString("key").orEmpty()
                            val cid = entry.arguments?.getLong("cardId")?.takeIf { it > 0L }
                            val needPick = entry.arguments?.getBoolean("unmatched") ?: false
                            val prefillOnly = entry.arguments?.getBoolean("prefillOnly") ?: false
                            val expIssuer = entry.arguments?.getString("expectedIssuer")?.takeIf { it.isNotBlank() }
                            val expLast4 = entry.arguments?.getString("expectedLast4")?.takeIf { it.isNotBlank() }
                            UploadUnlockStatementScreen(
                                pendingKey = key,
                                preferredCardId = cid,
                                initialNeedsCardPick = needPick,
                                prefillOnly = prefillOnly,
                                expectedIssuer = expIssuer,
                                expectedLast4 = expLast4,
                                initialError = unlockRetryError,
                                ledger = ledger,
                                cards = cardModels,
                                onBack = {
                                    unlockRetryError = null
                                    popBack()
                                },
                                onAddCard = {
                                    unlockRetryError = null
                                    nav.navigate("edit/0") {
                                        popUpTo(uploadUnlockBaseRoute) { inclusive = true }
                                    }
                                },
                                onSubmitUnlock = { pw, rememberPw ->
                                    unlockRetryError = null
                                    if (nav.previousBackStackEntry != null) {
                                        nav.popBackStack()
                                    }
                                    var unlockJob: kotlinx.coroutines.Job? = null
                                    unlockJob = scope.launch {
                                        statementLoading.begin(
                                            scope,
                                            "statement.pdf",
                                            onCancel = { unlockJob?.cancel() },
                                        )
                                        var res: StatementSync.Outcome? = null
                                        try {
                                            res = StatementSync.fix(
                                                context = this@MainActivity,
                                                key = key,
                                                password = pw,
                                                cardId = cid,
                                                remember = rememberPw,
                                                prefillOnly = prefillOnly,
                                                expectedIssuer = expIssuer,
                                                expectedLast4 = expLast4,
                                            )
                                        } catch (_: kotlinx.coroutines.CancellationException) {
                                            // Cancelled by user via Back or Cancel button on the loading overlay.
                                            return@launch
                                        } finally {
                                            statementLoading.end(
                                                scope,
                                                success = res?.statementId != null || res?.code == "prefill_ready",
                                            )
                                        }
                                        val outcome = res
                                        if (outcome.code == "locked") {
                                            unlockRetryError = "Incorrect password. Please try again."
                                            navigateToUnlock(key, cid, needPick, prefillOnly, expIssuer, expLast4)
                                        } else {
                                            handleImportOutcome(outcome, cid, false, expIssuer, expLast4)
                                        }
                                    }
                                },
                                onImported = { out ->
                                    unlockRetryError = null
                                    handleImportOutcome(out, cid, true, expIssuer, expLast4)
                                },
                            )
                        }
                        composable("mail") {
                            MailScreen(
                                ledger = ledger,
                                log = importLog,
                                cards = activeCardModels,
                                statements = statements,
                                needsYou = needsYou,
                                fixKey = fixKey,
                                onFixKeyConsumed = { fixKey = null },
                                onImport = { importPdfForCard(null) },
                                onImported = onMailFixImported,
                                onOpenStatement = { nav.navigate("statement/$it") },
                                onPasswords = { nav.navigate("passwords") },
                                sync = sync,
                                onSync = runSync,
                                onPickGoogleAccount = pickGoogleAccount,
                                onBack = popBack,
                            )
                        }
                        // "start" (optional): "scan" or "tap" opens the camera / NFC sheet once the screen is shown (app shortcuts).
                        composable(
                            "edit/{id}?start={start}",
                            arguments = listOf(
                                navArgument("id") { type = NavType.LongType },
                                navArgument("start") { type = NavType.StringType; nullable = true; defaultValue = null },
                            ),
                        ) { entry ->
                            val eid = entry.arguments?.getLong("id") ?: 0L
                            val activePrefill = if (eid == 0L) pendingCardPrefill else null
                            val activePrefillVersion = if (eid == 0L) pendingCardPrefillVersion else 0
                            val activePendingKey = if (eid == 0L) pendingImportKeyAfterAdd else null
                            // Clear any stale prefill/pending key when leaving Add Card (never when opening Upload & Unlock).
                            androidx.compose.runtime.DisposableEffect(eid) {
                                onDispose {
                                    val route = nav.currentBackStackEntry?.destination?.route
                                    if (route?.startsWith("edit") != true && route?.startsWith("upload_unlock") != true) {
                                        pendingImportError = null
                                    }
                                    if (eid == 0L && route?.startsWith("edit") != true && route?.startsWith("upload_unlock") != true) {
                                        pendingCardPrefill = null
                                        pendingImportKeyAfterAdd = null
                                    }
                                }
                            }
                            EditScreen(
                                cardId = eid,
                                repo = app.repo,
                                defaultLeads = app.prefs.defaultLeads,
                                prefs = app.prefs,
                                onDone = {
                                    if (activePendingKey != null) {
                                        pendingCardPrefill = null
                                        pendingImportKeyAfterAdd = null
                                        scope.launch { StatementSync.discardPending(this@MainActivity, activePendingKey) }
                                    }
                                    if (nav.currentBackStackEntry?.destination?.route?.startsWith("edit") == true) {
                                        if (nav.previousBackStackEntry != null) {
                                            nav.popBackStack()
                                        } else {
                                            nav.navigate("home") { popUpTo(0) { inclusive = true } }
                                        }
                                    }
                                },
                                onSavedHome = {
                                    if (activePendingKey != null) {
                                        pendingCardPrefill = null
                                        pendingImportKeyAfterAdd = null
                                    }
                                    if (!nav.popBackStack("home", inclusive = false)) {
                                        nav.navigate("home") { popUpTo(0) { inclusive = true } }
                                    }
                                },
                                startWith = entry.arguments?.getString("start"),
                                prefill = activePrefill,
                                prefillVersion = activePrefillVersion,
                                importError = pendingImportError,
                                importErrorVersion = pendingImportErrorVersion,
                                onCardSaved = if (activePendingKey != null) { savedId ->
                                    pendingCardPrefill = null
                                    pendingImportKeyAfterAdd = null
                                    if (!nav.popBackStack("home", inclusive = false)) {
                                        nav.navigate("home") { popUpTo(0) { inclusive = true } }
                                    }
                                    var saveImportJob: kotlinx.coroutines.Job? = null
                                    saveImportJob = scope.launch {
                                        statementLoading.begin(scope, "statement.pdf", onCancel = { saveImportJob?.cancel() })
                                        var res: StatementSync.Outcome? = null
                                        try {
                                            res = StatementSync.confirmImport(
                                                context = this@MainActivity,
                                                key = activePendingKey,
                                                cardId = savedId,
                                                allowOldStatement = false,
                                            )
                                            handleImportOutcome(res, savedId, false, null, null)
                                        } catch (_: kotlinx.coroutines.CancellationException) {
                                            // Cancelled by user via Back or Cancel button on the loading overlay.
                                        } finally {
                                            statementLoading.end(scope, success = res?.statementId != null)
                                        }
                                    }
                                } else null,
                                // Duplicate found: leave the form and show the card already saved.
                                onOpenCard = { id ->
                                    if (activePendingKey != null) {
                                        pendingCardPrefill = null
                                        pendingImportKeyAfterAdd = null
                                        scope.launch { StatementSync.discardPending(this@MainActivity, activePendingKey) }
                                    }
                                    if (nav.previousBackStackEntry != null) {
                                        nav.popBackStack()
                                    }
                                    nav.navigate("card/$id") { launchSingleTop = true }
                                },
                                onImportRequest = { cid, expIssuer, expLast4 ->
                                    if (cid == null) importPdfForNewCardPrefill(null, expIssuer, expLast4)
                                    else importPdfForCardWithExpected(cid, expIssuer, expLast4)
                                },
                            )
                        }
                        composable("settings") {
                            SettingsScreen(
                                app.prefs,
                                mailAccounts = connectedMailAccounts,
                                mailSyncRunning = sync.running,
                                onSyncMail = runSync,
                                onMail = { nav.navigate("mail") },
                                onPasswords = { nav.navigate("passwords") },
                                onBillReminders = { nav.navigate("bill_reminders") },
                                onBack = popBack,
                                onArchived = { nav.navigate("archived") },
                                archivedCount = archived.size,
                                onLockdownChanged = { completeDataLockdown = it },
                                onAllowScreenshotsChanged = { allowScreenshots = it },
                                onDataWiped = {
                                    completeDataLockdown = false
                                    allowScreenshots = false
                                    ownerRefreshTick++
                                    nav.popBackStack("home", inclusive = false)
                                },
                            )
                        }
                        composable("statement_parser") {
                            StatementParserScreen(onBack = { nav.popBackStack() })
                        }
                        composable("passwords") {
                            PasswordsScreen(
                                ledger = ledger,
                                cards = cardModels,
                                onBack = popBack,
                            )
                        }
                        composable("bill_reminders") {
                            val sample = everyCard.firstOrNull()
                            val sampleStmt = sample?.let { cw ->
                                statements.filter { it.cardId == cw.card.id }.maxByOrNull { it.statementEpochDay }
                            }
                            BillRemindersScreen(
                                sampleCard = sample,
                                sampleMinDuePaise = sampleStmt?.minDuePaise,
                                onBack = popBack,
                            )
                        }
                        composable("archived") {
                            ArchivedScreen(
                                cards = archived,
                                onOpen = { nav.navigate("card/$it") },
                                onRestore = { id -> scope.launch { app.repo.setArchived(id, false) } },
                                onDelete = { id -> scope.launch { app.repo.delete(id) } },
                                onBack = popBack,
                            )
                        }
                    }
                    }
                    }
                    }
                    }
                    // First run, over Home: until finished or skipped. Anyone who already has cards never sees it.
                    if (!onboarded && everyCard.isEmpty()) {
                        if (cards == null) {
                            // Still loading: cover Home so it doesn't flash before we know.
                            androidx.compose.material3.Surface(Modifier.fillMaxSize()) {}
                        } else {
                            OnboardingScreen(
                                prefs = app.prefs,
                                onOwnerNameChanged = { ownerRefreshTick++ },
                            ) { exit ->
                                app.prefs.onboarded = true
                                onboarded = true
                                when (exit) {
                                    is OnboardingExit.AddCard -> nav.navigate(exit.start?.let { "edit/0?start=$it" } ?: "edit/0")
                                    OnboardingExit.ImportStatement -> importPdfForCard(null)
                                    OnboardingExit.Later -> Unit
                                }
                            }
                        }
                    }
                    StatementParsingOverlay(
                        visible = statementLoading.visible,
                        completed = statementLoading.completed,
                        fileName = statementLoading.fileName,
                        onCancel = { statementLoading.cancel() },
                        onAutoDismiss = { statementLoading.dismissIfCompleted() },
                    )
                    CardSavingOverlay(
                        visible = cardSaving.visible,
                        cardName = cardSaving.cardName,
                        last4 = cardSaving.last4,
                        securityBadgeLabel = securityProfile.badgeLabel,
                    )
                    if (locked) {
                        // Added after every other Back handler, so it wins: Back never pops the screens behind the lock.
                        androidx.activity.compose.BackHandler { moveTaskToBack(true) }
                        if (showSplash) {
                            // Keeps protected data covered behind the 1s splash before mounting the Lock Dialog above it.
                            Box(Modifier.fillMaxSize()) {
                                androidx.compose.material3.Surface(Modifier.fillMaxSize()) {}
                            }
                        } else {
                            LockScreen(
                                onUnlock = {
                                    scope.launch {
                                        if (Auth.authenticate(this@MainActivity, "Unlock CC Manager")) locked = false
                                    }
                                },
                                onBack = { moveTaskToBack(true) },
                            )
                        }
                    }
                    if (showSplash) {
                        SplashOverlay { showSplash = false }
                    }
                    if (personalizeOwnerSheet && !locked && !showSplash) {
                        PersonalizeOwnerSheet(
                            owner = ownerState,
                            onDismiss = { personalizeOwnerSheet = false },
                            onSaveCustom = { custom ->
                                setCustomOwnerOverride(this@MainActivity, custom)
                                ownerRefreshTick++
                                personalizeOwnerSheet = false
                            },
                            onResetDefault = {
                                setCustomOwnerOverride(this@MainActivity, null)
                                ownerRefreshTick++
                            },
                        )
                    }
                    if (isInPhoneCall && !callWarningAckedForCurrentCall && !locked && !showSplash) {
                        PhoneCallScamWarningDialog(
                            onAcknowledge = { callWarningAckedForCurrentCall = true },
                        )
                    }
                    importPrompt?.takeIf { !locked && !showSplash }?.let { prompt ->
                        when (prompt.code) {
                            "duplicate_reprocess" -> {
                                ConfirmDialog(
                                    title = "Reprocess this statement?",
                                    body = "The exact PDF is already saved. Reprocessing will replace its extracted summary and transactions; manual edits to this statement's transactions will be lost.",
                                    confirmLabel = "Reprocess",
                                    destructive = true,
                                    onDismiss = {
                                        importPrompt = null
                                        scope.launch { StatementSync.discardPending(this@MainActivity, prompt.key) }
                                    },
                                    onConfirm = {
                                        importPrompt = null
                                        var reprocessJob: kotlinx.coroutines.Job? = null
                                        reprocessJob = scope.launch {
                                            statementLoading.begin(scope, "statement.pdf", onCancel = { reprocessJob?.cancel() })
                                            var result: StatementSync.Outcome? = null
                                            try {
                                                result = StatementSync.reprocessDuplicate(this@MainActivity, prompt.key)
                                                handleImportOutcome(result, result.matchedCardId, false, null, null)
                                            } catch (_: kotlinx.coroutines.CancellationException) {
                                                // Cancelled by user.
                                            } finally {
                                                statementLoading.end(scope, success = result?.statementId != null)
                                            }
                                        }
                                    },
                                )
                            }
                            "confirm_card_match" -> {
                                val detectedSummary = listOfNotNull(
                                    prompt.detectedIssuer?.takeIf { it != "Other" },
                                    prompt.detectedLast4?.let { "•• $it" },
                                ).joinToString(" ")
                                val targetCardLabel = buildString {
                                    append(prompt.matchedCardName.orEmpty().ifBlank { "this card" })
                                    prompt.detectedLast4?.let { append(" (•• ").append(it).append(")") }
                                }
                                val bodyText = if (prompt.sourceCardName != null) {
                                    "This statement shows ${detectedSummary.ifBlank { targetCardLabel }}, which doesn't match ${prompt.sourceCardName}.\n\nDoes this statement belong to $targetCardLabel?"
                                } else {
                                    "Detected ${detectedSummary.ifBlank { targetCardLabel }}. Does this statement belong to $targetCardLabel?"
                                }
                                ConfirmDialog(
                                    title = "Match statement to card?",
                                    body = bodyText,
                                    confirmLabel = "Yes, populate",
                                    destructive = false,
                                    onDismiss = {
                                        importPrompt = null
                                        scope.launch { StatementSync.discardPending(this@MainActivity, prompt.key) }
                                    },
                                    onConfirm = {
                                        val cid = prompt.matchedCardId
                                        importPrompt = null
                                        if (cid != null) {
                                            var confirmJob: kotlinx.coroutines.Job? = null
                                            confirmJob = scope.launch {
                                                statementLoading.begin(scope, "statement.pdf", onCancel = { confirmJob?.cancel() })
                                                var res: StatementSync.Outcome? = null
                                                try {
                                                    res = StatementSync.confirmImport(
                                                        context = this@MainActivity,
                                                        key = prompt.key,
                                                        cardId = cid,
                                                        allowOldStatement = false,
                                                    )
                                                    handleImportOutcome(res, cid, false, null, null)
                                                } catch (_: kotlinx.coroutines.CancellationException) {
                                                    // Cancelled by user.
                                                } finally {
                                                    statementLoading.end(scope, success = res?.statementId != null)
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                            "card_not_in_app" -> {
                                ConfirmDialog(
                                    title = "Card not in app",
                                    body = "${prompt.message}\n\nWould you like to add this card now with the bank, last 4 digits, limit, and billing dates filled from the statement?",
                                    confirmLabel = "Add card",
                                    destructive = false,
                                    onDismiss = {
                                        importPrompt = null
                                        scope.launch { StatementSync.discardPending(this@MainActivity, prompt.key) }
                                    },
                                    onConfirm = {
                                        importPrompt = null
                                        pendingCardPrefill = prompt.prefill
                                        pendingCardPrefillVersion++
                                        pendingImportKeyAfterAdd = prompt.key.takeIf { it.isNotBlank() }
                                        nav.navigate("edit/0")
                                    },
                                )
                            }
                            "confirm_old_statement" -> {
                                ConfirmDialog(
                                    title = "Old statement",
                                    body = prompt.message,
                                    confirmLabel = "Proceed",
                                    destructive = false,
                                    onDismiss = {
                                        importPrompt = null
                                        scope.launch { StatementSync.discardPending(this@MainActivity, prompt.key) }
                                    },
                                    onConfirm = {
                                        val cid = prompt.matchedCardId
                                        importPrompt = null
                                        if (cid != null) {
                                            var oldConfirmJob: kotlinx.coroutines.Job? = null
                                            oldConfirmJob = scope.launch {
                                                statementLoading.begin(scope, "statement.pdf", onCancel = { oldConfirmJob?.cancel() })
                                                var res: StatementSync.Outcome? = null
                                                try {
                                                    res = StatementSync.confirmImport(
                                                        context = this@MainActivity,
                                                        key = prompt.key,
                                                        cardId = cid,
                                                        allowOldStatement = true,
                                                    )
                                                    handleImportOutcome(res, cid, false, null, null)
                                                } catch (_: kotlinx.coroutines.CancellationException) {
                                                    // Cancelled by user.
                                                } finally {
                                                    statementLoading.end(scope, success = res?.statementId != null)
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?, shortcuts: Boolean = true) {
        val id = intent?.getLongExtra(Notifications.EXTRA_OPEN_CARD, -1L) ?: -1L
        if (id > 0) {
            pendingCard = id
            pendingCardUpload = intent?.getBooleanExtra(Notifications.EXTRA_OPEN_UPLOAD, false) == true
        }
        val sid = intent?.getLongExtra(Notifications.EXTRA_OPEN_STATEMENT, -1L) ?: -1L
        if (sid > 0) pendingStatement = sid
        // Launcher shortcuts (res/xml/shortcuts.xml).
        if (shortcuts) when (intent?.action) {
            ACTION_ADD_CARD -> pendingAdd = SHORTCUT_ADD
            ACTION_SCAN_CARD -> pendingAdd = "scan"
            ACTION_TAP_CARD -> pendingAdd = "tap"
        }
        // A PDF shared from another app (e.g. a Gmail attachment). Reject untrusted schemes and internal app files.
        // Exception: offline statement PDF import remains allowed even during Complete Data Lockdown.
        if (intent?.action == Intent.ACTION_SEND && intent.type == "application/pdf") {
            @Suppress("DEPRECATION")
            val uri = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_STREAM) as? android.net.Uri
            if (uri != null && isSafeIncomingPdfUri(uri)) pendingImport = uri
        }
    }

    private fun isSafeIncomingPdfUri(uri: android.net.Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme == "content") {
            val auth = uri.authority ?: return false
            return auth != packageName && !auth.startsWith("$packageName.")
        }
        if (scheme == "file") {
            val path = uri.path ?: return false
            val target = runCatching { java.io.File(path).canonicalPath }.getOrNull() ?: return false
            val ownData = runCatching { java.io.File(applicationInfo.dataDir).canonicalPath }.getOrNull()
            return ownData == null || !target.startsWith(ownData)
        }
        return false
    }

    override fun onStart() {
        super.onStart()
        val app = CardsApp.from(this)

        securityProfile = DeviceSecurity.inspect(this)
        deviceSecure = securityProfile.deviceLockEnabled
        completeDataLockdown = app.prefs.completeDataLockdown
        if (!deviceSecure || !app.prefs.onboarded || !app.prefs.appLockEnabled) {
            locked = false
            return
        }
        val timeoutSec = app.prefs.lockTimeoutSec
        if (timeoutSec >= 0) {
            val timeoutMs = timeoutSec * 1000L
            val now = SystemClock.elapsedRealtime()
            val pickerGraceActive = pickingAccount && pickingAccountAt > 0L && (now - pickingAccountAt) < 120_000L
            if (backgroundedAt > 0 && !Auth.inProgress && !pickerGraceActive && now - backgroundedAt >= timeoutMs) {
                locked = true
            }
        }
        pickingAccount = false
        pickingAccountAt = 0L
        backgroundedAt = 0
    }

    override fun onStop() {
        super.onStop()
        if (!Auth.inProgress && !isChangingConfigurations) backgroundedAt = SystemClock.elapsedRealtime()
    }
}
