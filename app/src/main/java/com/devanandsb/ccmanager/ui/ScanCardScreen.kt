package com.devanandsb.ccmanager.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview as CameraPreview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.devanandsb.ccmanager.data.CardKind
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.devanandsb.ccmanager.capture.CardText
import com.devanandsb.ccmanager.capture.ScannedCard
import com.devanandsb.ccmanager.capture.SpatialLine
import com.devanandsb.ccmanager.domain.BinLookup
import com.devanandsb.ccmanager.domain.Issuers
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun ScanCardScreen(onResult: (ScannedCard) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isDark = LocalIsDark.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    var captured by remember { mutableStateOf<ScannedCard?>(null) }
    var resolvedIssuer by remember { mutableStateOf<String?>(null) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        asked = true
        val activity = context as? android.app.Activity
        blocked = !ok && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
    }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!granted && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) granted = true
    }

    // Show the luxury tick emblem inside the reticle, resolve BIN issuer, then redirect to Add Card
    LaunchedEffect(captured) {
        val s = captured ?: return@LaunchedEffect
        playScanSuccessFeedback(context)
        val digits = s.number.orEmpty().filter(Char::isDigit)
        val binInfo = if (digits.length >= 6) {
            withContext(Dispatchers.IO) { BinLookup.find(context, digits) }
        } else null

        val binIssuer = binInfo?.issuer?.takeIf { name -> Issuers.all.any { it.name == name } }
        resolvedIssuer = s.issuer ?: binIssuer
        delay(1800.milliseconds)
        onResult(
            ScannedCard(
                number = s.number,
                expiry = s.expiry,
                issuer = s.issuer ?: binIssuer,
            ),
        )
    }

    val stageBg = if (granted) Color(0xFF06070B) else MaterialTheme.colorScheme.background

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        SecureDialogWindow()
        Box(Modifier.fillMaxSize().background(stageBg)) {
            if (granted) {
                CameraReader(
                    captured = captured,
                    resolvedIssuer = resolvedIssuer,
                    onCaptured = { s ->
                        if (captured == null) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            captured = s
                        }
                    },
                )
            } else if (asked) {
                Box(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.align(Alignment.Center).padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "Camera access is off",
                            color = MaterialTheme.colorScheme.onBackground,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            if (blocked) "Turn on Camera in this app's permissions to scan a card, or type the details instead."
                            else "Allow the camera to scan a card, or type the details instead.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        TextButton(onClick = {
                            if (blocked) {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                try { context.startActivity(intent) } catch (_: Exception) {}
                            } else {
                                permission.launch(Manifest.permission.CAMERA)
                            }
                        }) { Text(if (blocked) "Open settings" else "Allow camera") }
                    }
                }
            }

            // Close pill always accessible at top-left
            val closeBg = if (granted) Color.Black.copy(alpha = 0.58f) else MaterialTheme.colorScheme.surfaceContainerHigh
            val closeBorder = when {
                granted -> Color.White.copy(alpha = 0.25f)
                isDark -> Color.White.copy(alpha = 0.09f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
            val closeTint = if (granted) Color.White else MaterialTheme.colorScheme.onSurface
            Box(
                Modifier
                    .statusBarsPadding()
                    .padding(14.dp)
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(closeBg)
                    .border(0.75.dp, closeBorder, CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, "Close", tint = closeTint, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
@Composable
private fun CameraReader(
    captured: ScannedCard?,
    resolvedIssuer: String?,
    onCaptured: (ScannedCard) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val currentOnCaptured by rememberUpdatedState(onCaptured)
    var hint by remember { mutableStateOf("Fit the card inside the frame") }
    var locking by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var focusTap by remember { mutableStateOf<Offset?>(null) }
    // Keep CameraX's default PERFORMANCE mode (auto-selects SurfaceView or TextureView safely).
    // Forcing TextureView (COMPATIBLE) inside a Compose Dialog can crash on some GPU/driver stacks.
    val preview = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    LaunchedEffect(focusTap) {
        if (focusTap != null) {
            delay(650.milliseconds)
            focusTap = null
        }
    }

    DisposableEffect(owner, preview) {
        val appContext = context.applicationContext
        val main = ContextCompat.getMainExecutor(context)
        val disposed = AtomicBoolean(false)
        val inFlight = AtomicInteger(0)
        val recognizerClosed = AtomicBoolean(false)
        var executor: java.util.concurrent.ExecutorService? = null
        var recognizer: com.google.mlkit.vision.text.TextRecognizer? = null
        var providerRef: ProcessCameraProvider? = null
        var analysisRef: ImageAnalysis? = null
        var previewUseCaseRef: CameraPreview? = null

        fun maybeCloseRecognizer() {
            if (disposed.get() && inFlight.get() == 0 && recognizerClosed.compareAndSet(false, true)) {
                try { recognizer?.close() } catch (_: Throwable) {}
                try { executor?.shutdown() } catch (_: Throwable) {}
            }
        }

        val initError = try {
            executor = Executors.newSingleThreadExecutor()
            recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            null
        } catch (t: Throwable) {
            t
        }

        if (initError != null) {
            hint = "Scanner unavailable (${initError.javaClass.simpleName})"
            onDispose {
                disposed.set(true)
                maybeCloseRecognizer()
            }
        } else {
            val activeExecutor = executor!!
            val activeRecognizer = recognizer!!
            var lastNumber: String? = null
            var missCount = 0
            var expiry: String? = null
            var issuer: String? = null
            var done = false

            val resolutionSelector = try {
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build()
            } catch (_: Throwable) {
                null
            }

            fun makeAnalysis(selector: ResolutionSelector?): ImageAnalysis {
                val builder = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                if (selector != null) builder.setResolutionSelector(selector)
                val useCase = builder.build()
                useCase.setAnalyzer(activeExecutor) { proxy ->
                    var delegated = false
                    try {
                        val media = proxy.image
                        if (media == null || done || disposed.get()) {
                            return@setAnalyzer
                        }
                        val rotation = proxy.imageInfo.rotationDegrees
                        val frameH = if (rotation == 90 || rotation == 270) proxy.width else proxy.height
                        val inputImage = InputImage.fromMediaImage(media, rotation)
                        inFlight.incrementAndGet()
                        delegated = true
                        activeRecognizer.process(inputImage)
                            .addOnSuccessListener(main) { text ->
                                if (done || disposed.get()) return@addOnSuccessListener
                                try {
                                    val allLines = text.textBlocks.flatMap { block ->
                                        block.lines.mapNotNull { line ->
                                            val b = line.boundingBox ?: return@mapNotNull null
                                            SpatialLine(line.text, b.left, b.top, b.right, b.bottom)
                                        }
                                    }
                                    val centerTop = frameH * 0.16f
                                    val centerBottom = frameH * 0.84f
                                    val centerLines = allLines.filter { it.centerY in centerTop..centerBottom }
                                    val centerParsed = if (centerLines.isNotEmpty()) CardText.parseSpatial(centerLines) else null
                                    val fullParsed = CardText.parseSpatial(allLines)
                                    val seen = when {
                                        centerParsed?.number != null -> ScannedCard(
                                            number = centerParsed.number,
                                            expiry = centerParsed.expiry ?: fullParsed.expiry,
                                            issuer = centerParsed.issuer ?: fullParsed.issuer,
                                        )
                                        fullParsed.number != null -> fullParsed
                                        else -> CardText.parse(text.text)
                                    }

                                    if (seen.expiry != null) expiry = seen.expiry
                                    if (seen.issuer != null) issuer = seen.issuer
                                    val n = seen.number
                                    when {
                                        n != null && n == lastNumber -> {
                                            done = true
                                            locking = true
                                            hint = "Opening Add card…"
                                            currentOnCaptured(ScannedCard(n, expiry, issuer))
                                        }
                                        n != null -> {
                                            lastNumber = n
                                            missCount = 0
                                            locking = true
                                            hint = "Hold steady — locking digits…"
                                        }
                                        lastNumber != null && missCount < 4 -> {
                                            missCount++
                                            locking = true
                                        }
                                        else -> {
                                            lastNumber = null
                                            missCount = 0
                                            locking = false
                                            hint = "Fit the card inside the frame"
                                        }
                                    }
                                } catch (_: Throwable) {
                                    if (!done && !disposed.get()) hint = "Hold steady or tap to focus"
                                }
                            }
                            .addOnFailureListener(main) {
                                if (!done && !disposed.get()) {
                                    hint = "Hold steady or tap to focus"
                                }
                            }
                            .addOnCompleteListener {
                                try { proxy.close() } catch (_: Throwable) {}
                                inFlight.decrementAndGet()
                                maybeCloseRecognizer()
                            }
                    } catch (_: Throwable) {
                        // Never let an unexpected camera/ML Kit error kill the analyzer thread.
                    } finally {
                        if (!delegated) {
                            try { proxy.close() } catch (_: Throwable) {}
                        }
                    }
                }
                return useCase
            }

            fun bindCamera(provider: ProcessCameraProvider, selector: CameraSelector, resSelector: ResolutionSelector?): Camera {
                val pBuilder = CameraPreview.Builder()
                if (resSelector != null) pBuilder.setResolutionSelector(resSelector)
                val p = pBuilder.build().also { it.surfaceProvider = preview.surfaceProvider }
                val a = makeAnalysis(resSelector)
                previewUseCaseRef = p
                analysisRef = a
                provider.unbindAll()
                return provider.bindToLifecycle(owner, selector, p, a)
            }

            try {
                val future = ProcessCameraProvider.getInstance(appContext)
                future.addListener({
                    if (disposed.get() || owner.lifecycle.currentState == Lifecycle.State.DESTROYED) return@addListener
                    val provider = try {
                        future.get()
                    } catch (t: Throwable) {
                        hint = "Couldn't open the camera (${t.javaClass.simpleName})"
                        return@addListener
                    }
                    providerRef = provider
                    val selector = when {
                        runCatching { provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(true) ->
                            CameraSelector.DEFAULT_BACK_CAMERA
                        runCatching { provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false) ->
                            CameraSelector.DEFAULT_FRONT_CAMERA
                        else -> {
                            hint = "No camera available on this device"
                            return@addListener
                        }
                    }
                    val cam = try {
                        bindCamera(provider, selector, resolutionSelector)
                    } catch (_: Throwable) {
                        // Retry with CameraX's default resolution if the HAL rejected 1280×720.
                        try {
                            analysisRef?.clearAnalyzer()
                            bindCamera(provider, selector, null)
                        } catch (t2: Throwable) {
                            hint = "Couldn't open the camera (${t2.javaClass.simpleName})"
                            return@addListener
                        }
                    }
                    boundCamera = cam
                    hasFlash = try { cam.cameraInfo.hasFlashUnit() } catch (_: Throwable) { false }
                    preview.post {
                        try {
                            if (!disposed.get() && preview.isAttachedToWindow && preview.width > 0 && preview.height > 0) {
                                val pt = preview.meteringPointFactory.createPoint(preview.width / 2f, preview.height / 2f)
                                val action = FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                                    .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                    .build()
                                cam.cameraControl.startFocusAndMetering(action)
                            }
                        } catch (_: Throwable) {}
                    }
                }, main)
            } catch (t: Throwable) {
                hint = "Couldn't start camera (${t.javaClass.simpleName})"
            }

            onDispose {
                disposed.set(true)
                done = true
                try { boundCamera?.cameraControl?.enableTorch(false) } catch (_: Throwable) {}
                try {
                    val p = previewUseCaseRef
                    val a = analysisRef
                    if (p != null && a != null) providerRef?.unbind(p, a) else providerRef?.unbindAll()
                } catch (_: Throwable) {}
                try { analysisRef?.clearAnalyzer() } catch (_: Throwable) {}
                maybeCloseRecognizer()
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(boundCamera, preview) {
                detectTapGestures { offset ->
                    val cam = boundCamera ?: return@detectTapGestures
                    focusTap = offset
                    try {
                        if (preview.isAttachedToWindow && preview.width > 0 && preview.height > 0) {
                            val pt = preview.meteringPointFactory.createPoint(offset.x, offset.y)
                            val action = FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                .build()
                            cam.cameraControl.startFocusAndMetering(action)
                        }
                    } catch (_: Throwable) {}
                }
            },
    ) {
        AndroidView({ preview }, Modifier.fillMaxSize())

        focusTap?.let { pos ->
            Box(
                Modifier
                    .offset { IntOffset((pos.x - 28.dp.toPx()).roundToInt(), (pos.y - 28.dp.toPx()).roundToInt()) }
                    .size(56.dp)
                    .border(1.5.dp, Color.White.copy(alpha = 0.88f), CircleShape),
            )
        }

        ScanOverlayContent(
            captured = captured,
            resolvedIssuer = resolvedIssuer,
            locking = locking,
            hint = hint,
            hasFlash = hasFlash,
            torchOn = torchOn,
            onToggleTorch = {
                val next = !torchOn
                torchOn = next
                try { boundCamera?.cameraControl?.enableTorch(next) } catch (_: Throwable) {}
            },
        )
    }
}

@Composable
private fun ScanOverlayContent(
    captured: ScannedCard?,
    resolvedIssuer: String?,
    locking: Boolean,
    hint: String,
    hasFlash: Boolean,
    torchOn: Boolean,
    onToggleTorch: () -> Unit,
) {
    val sweepTransition = rememberInfiniteTransition(label = "scanSweep")
    val sweep by sweepTransition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Reverse),
        label = "laserY",
    )
    val isCaptured = captured != null
    val isLocked = locking || isCaptured
    val frameColor = if (isLocked) Good else MaterialTheme.colorScheme.primary

    Box(Modifier.fillMaxSize()) {
        // Top camera bar: centered ON-DEVICE SCANNER label + right flash button (close button sits at top-left in parent)
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .height(42.dp),
        ) {
            Text(
                "ON-DEVICE SCANNER",
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.Center),
            )
            if (hasFlash) {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (torchOn) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.58f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                        .clickable(onClick = onToggleTorch),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (torchOn) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                        if (torchOn) "Flash on" else "Flash off",
                        tint = if (torchOn) MaterialTheme.colorScheme.onPrimary else Color.White,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }

        Column(
            Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(CARD_RATIO)
                    .clip(RoundedCornerShape(28.dp))
                    .background(if (isCaptured) Color(0xFF0C1210).copy(alpha = 0.86f) else Color.Transparent)
                    .border(1.5.dp, frameColor.copy(alpha = if (isLocked) 0.80f else 0.40f), RoundedCornerShape(28.dp))
                    .drawBehind {
                        drawLockBrackets(
                            color = frameColor,
                            cornerRadius = 28.dp.toPx(),
                            armLength = 24.dp.toPx(),
                            strokeWidth = 3.5.dp.toPx(),
                            inset = 2.dp.toPx(),
                        )
                        if (!isCaptured) {
                            val y = sweep * size.height
                            drawLine(
                                Brush.horizontalGradient(
                                    listOf(Color.Transparent, frameColor.copy(alpha = 0.92f), Color.Transparent),
                                ),
                                start = Offset(16.dp.toPx(), y),
                                end = Offset(size.width - 16.dp.toPx(), y),
                                strokeWidth = 2.5.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = isCaptured,
                    enter = fadeIn(tween(220)) + scaleIn(initialScale = 0.78f, animationSpec = tween(260)),
                ) {
                    val last4 = captured?.number.orEmpty().filter(Char::isDigit).takeLast(4)
                    val summaryLabel = listOfNotNull(
                        (resolvedIssuer ?: captured?.issuer)?.takeIf { it.isNotBlank() },
                        last4.takeIf { it.length == 4 }?.let { "•••• $it" },
                    ).joinToString(" · ")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.padding(horizontal = 20.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                Modifier
                                    .size(92.dp)
                                    .clip(CircleShape)
                                    .background(Good.copy(alpha = 0.14f))
                                    .border(1.dp, Good.copy(alpha = 0.30f), CircleShape),
                            )
                            Box(
                                Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(Good)
                                    .border(3.dp, Good.copy(alpha = 0.25f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = "Card scanned",
                                    tint = Color.White,
                                    modifier = Modifier.size(34.dp),
                                )
                            }
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                "CARD SCANNED",
                                color = Good,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            )
                            if (summaryLabel.isNotBlank()) {
                                Text(
                                    summaryLabel,
                                    color = Color.White,
                                    style = MonoSmall,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
            Surface(
                shape = CircleShape,
                color = if (isLocked) Good.copy(alpha = 0.90f) else Color.Black.copy(alpha = 0.68f),
                modifier = Modifier.border(0.6.dp, Color.White.copy(alpha = 0.16f), CircleShape),
            ) {
                Text(
                    if (isCaptured) "Card captured · Opening Add card…" else hint,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                )
            }
            Text(
                "Card details stay offline on your phone and are never uploaded.",
                color = Color.White.copy(alpha = 0.76f),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun DrawScope.drawLockBrackets(
    color: Color,
    cornerRadius: Float,
    armLength: Float,
    strokeWidth: Float,
    inset: Float = 0f,
) {
    val w = size.width
    val h = size.height
    val r = cornerRadius.coerceAtMost((minOf(w, h) - inset * 2f) / 3f)
    val arm = armLength.coerceAtMost((minOf(w, h) - inset * 2f - r * 2f) / 2.2f)
    val style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val tl = Path().apply {
        moveTo(inset, inset + r + arm)
        lineTo(inset, inset + r)
        arcTo(Rect(inset, inset, inset + r * 2f, inset + r * 2f), 180f, 90f, false)
        lineTo(inset + r + arm, inset)
    }
    val tr = Path().apply {
        moveTo(w - inset - r - arm, inset)
        lineTo(w - inset - r, inset)
        arcTo(Rect(w - inset - r * 2f, inset, w - inset, inset + r * 2f), 270f, 90f, false)
        lineTo(w - inset, inset + r + arm)
    }
    val br = Path().apply {
        moveTo(w - inset, h - inset - r - arm)
        lineTo(w - inset, h - inset - r)
        arcTo(Rect(w - inset - r * 2f, h - inset - r * 2f, w - inset, h - inset), 0f, 90f, false)
        lineTo(w - inset - r - arm, h - inset)
    }
    val bl = Path().apply {
        moveTo(inset + r + arm, h - inset)
        lineTo(inset + r, h - inset)
        arcTo(Rect(inset, h - inset - r * 2f, inset + r * 2f, h - inset), 90f, 90f, false)
        lineTo(inset, h - inset - r - arm)
    }
    drawPath(tl, color, style = style)
    drawPath(tr, color, style = style)
    drawPath(br, color, style = style)
    drawPath(bl, color, style = style)
}

@Preview(showBackground = true)
@Composable
fun ScanCardCapturedPreview() {
    CardsTheme {
        Box(Modifier.fillMaxSize().background(Color(0xFF06070B))) {
            ScanOverlayContent(
                captured = ScannedCard("4111111111111111", "08/29", "HDFC Bank"),
                resolvedIssuer = "HDFC Bank",
                locking = true,
                hint = "Opening Add card…",
                hasFlash = true,
                torchOn = false,
                onToggleTorch = {},
            )
        }
    }
}
