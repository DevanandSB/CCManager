package com.devanandsb.ccmanager.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddCard
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Contactless
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.PhonelinkLock
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.devanandsb.ccmanager.data.Prefs
import com.devanandsb.ccmanager.reminders.Notifications
import kotlinx.coroutines.launch

sealed interface OnboardingExit {
    data class AddCard(val start: String?) : OnboardingExit
    data object ImportStatement : OnboardingExit
    data object Later : OnboardingExit
}

private const val PAGES = 3

@Composable
fun OnboardingScreen(
    prefs: Prefs,
    onOwnerNameChanged: () -> Unit = {},
    onExit: (OnboardingExit) -> Unit,
) {
    val context = LocalContext.current
    val pager = rememberPagerState { PAGES }
    val scope = rememberCoroutineScope()
    var nameDraft by rememberEncryptedSaveable("onboarding_owner_name") { getCustomOwnerOverride(context).orEmpty() }

    fun saveOwnerName(value: String) {
        setCustomOwnerOverride(context, value.trim().takeIf { it.isNotBlank() })
        onOwnerNameChanged()
    }

    fun finish(exit: OnboardingExit) {
        saveOwnerName(nameDraft)
        onExit(exit)
    }

    val restore = if (LocalInspectionMode.current) ({}) else rememberRestoreBackup { finish(OnboardingExit.Later) }
    val last = pager.currentPage == PAGES - 1
    BackHandler(pager.currentPage > 0) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val isDark = LocalIsDark.current

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawCircle(
                        Brush.radialGradient(
                            listOf(primary.copy(alpha = if (isDark) 0.16f else 0.08f), Color.Transparent),
                            center = Offset(size.width * 0.85f, size.height * 0.12f),
                            radius = size.width * 0.95f,
                        ),
                    )
                    drawCircle(
                        Brush.radialGradient(
                            listOf(secondary.copy(alpha = if (isDark) 0.10f else 0.05f), Color.Transparent),
                            center = Offset(size.width * 0.10f, size.height * 0.55f),
                            radius = size.width * 0.78f,
                        ),
                    )
                },
        ) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                // Architectural top bar with segmented progress rail
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Gutter, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppLogoBadge(size = 36.dp)
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        repeat(PAGES) { idx ->
                            val reached = idx <= pager.currentPage
                            val fillState = animateFloatAsState(
                                if (reached) 1f else 0f,
                                spring(stiffness = Spring.StiffnessLow),
                                label = "seg$idx",
                            )
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            scaleX = fillState.value
                                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                                        }
                                        .clip(CircleShape)
                                        .background(primary),
                                )
                            }
                        }
                    }
                    if (!last) {
                        Surface(
                            shape = CircleShape,
                            color = if (isDark) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
                            modifier = Modifier
                                .clip(CircleShape)
                                .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.60f), CircleShape)
                                .clickable { finish(OnboardingExit.Later) },
                        ) {
                            Text(
                                "Skip",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    } else {
                        Spacer(Modifier.width(48.dp))
                    }
                }

                HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
                    when (page) {
                        0 -> WelcomePage(
                            nameDraft = nameDraft,
                            onNameChange = { v ->
                                if (v.length <= 28) {
                                    nameDraft = v
                                    saveOwnerName(v)
                                }
                            },
                        )
                        1 -> RemindersPage(prefs)
                        else -> FirstCardPage(
                            onAdd = { kind ->
                                if (kind == "statement") finish(OnboardingExit.ImportStatement)
                                else finish(OnboardingExit.AddCard(kind))
                            },
                            onRestore = restore,
                        )
                    }
                }

                // Bottom CTA Rail
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Gutter, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "${pager.currentPage + 1} / $PAGES",
                        style = MaterialTheme.typography.labelMedium.tabular,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (last) {
                        TextButton(onClick = { finish(OnboardingExit.Later) }) {
                            Text("Maybe later", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                        }
                    } else {
                        Button(
                            onClick = {
                                if (pager.currentPage == 0) saveOwnerName(nameDraft)
                                scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 0.dp),
                            modifier = Modifier
                                .height(50.dp)
                                .shadow(12.dp, CircleShape, ambientColor = primary.copy(alpha = 0.30f)),
                        ) {
                            Text("Next", style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, "Next", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingStage(
    visual: @Composable () -> Unit,
    kicker: String,
    headline: String,
    caption: String? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Gutter),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(236.dp),
            contentAlignment = Alignment.Center,
        ) { visual() }
        Spacer(Modifier.height(6.dp))
        Text(
            kicker.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            headline,
            style = MaterialTheme.typography.displayMedium.copy(
                lineHeight = 36.sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (!caption.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                caption,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(18.dp))
        body()
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun VaultDeckShowcase() {
    val floatAnim = rememberInfiniteTransition(label = "deckFloat")
    val drift = floatAnim.animateFloat(
        initialValue = -4f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(tween(2800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "drift",
    )
    val isDark = LocalIsDark.current
    val shape = MaterialTheme.shapes.extraLarge
    val accent = MaterialTheme.colorScheme.primary

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // Left rear brushed titanium card
        Box(
            Modifier
                .width(196.dp)
                .aspectRatio(CARD_RATIO)
                .offset(x = (-42).dp)
                .graphicsLayer {
                    translationY = (drift.value * 0.6f).dp.toPx()
                    rotationZ = -13f
                    alpha = 0.88f
                }
                .clip(shape)
                .background(Brush.linearGradient(listOf(Color(0xFFD2D5DF), Color(0xFF7B8091))))
                .border(0.7.dp, Color.White.copy(alpha = 0.45f), shape),
        )
        // Right rear warm platinum-obsidian card
        Box(
            Modifier
                .width(196.dp)
                .aspectRatio(CARD_RATIO)
                .offset(x = 44.dp)
                .graphicsLayer {
                    translationY = (-drift.value * 0.5f).dp.toPx()
                    rotationZ = 12f
                    alpha = 0.92f
                }
                .clip(shape)
                .background(Brush.linearGradient(listOf(Color(0xFF2C303D), Color(0xFF1E2027), Color(0xFF111216))))
                .border(0.7.dp, accent.copy(alpha = 0.25f), shape),
        )
        // Front flagship Private Vault Brushed Platinum card
        Box(
            Modifier
                .width(236.dp)
                .aspectRatio(CARD_RATIO)
                .graphicsLayer {
                    translationY = (-drift.value).dp.toPx()
                }
                .shadow(24.dp, shape, ambientColor = accent.copy(alpha = if (isDark) 0.35f else 0.20f))
                .clip(shape)
                .background(Brush.linearGradient(listOf(Color(0xFF262933), Color(0xFF15171D), Color(0xFF0C0D11))))
                .border(
                    1.dp,
                    Brush.linearGradient(listOf(accent.copy(alpha = 0.55f), Color.White.copy(alpha = 0.16f))),
                    shape,
                ),
        ) {
            Box(Modifier.matchParentSize().background(Brush.linearGradient(0f to Color.White.copy(alpha = 0.10f), 0.5f to Color.Transparent)))
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.10f),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Outlined.PhonelinkLock, null, tint = accent, modifier = Modifier.size(12.dp))
                            Text(
                                "ON YOUR PHONE",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                color = Color(0xFFF3EFE6),
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Outlined.Contactless, null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(17.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Canvas(
                        Modifier
                            .size(width = 30.dp, height = 22.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFFE5E7EB), Color(0xFF9CA3AF)))),
                    ) {
                        drawRoundRect(
                            Color(0x440D1028),
                            Offset(size.width * 0.28f, size.height * 0.18f),
                            Size(size.width * 0.44f, size.height * 0.64f),
                            CornerRadius(2.dp.toPx()),
                            style = Stroke(0.8.dp.toPx()),
                        )
                    }
                    Text(
                        "••••  ••••  4821",
                        style = MonoMedium.copy(fontSize = 13.sp),
                        color = Color.White.copy(alpha = 0.92f),
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "PRIVATE VAULT",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                        color = accent,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy((-7).dp)) {
                        Box(Modifier.size(18.dp).clip(CircleShape).background(accent))
                        Box(Modifier.size(18.dp).clip(CircleShape).background(Color(0xE6F4F6FF)))
                    }
                }
            }
        }
    }
}

@Composable
private fun WelcomePage(
    nameDraft: String,
    onNameChange: (String) -> Unit,
) {
    OnboardingStage(
        visual = { VaultDeckShowcase() },
        kicker = "Private Vault",
        headline = "Every card,\none quiet place.",
    ) {
        VaultCardContainer(
            shape = MaterialTheme.shapes.large,
            contentPadding = PaddingValues(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "How should we address you?",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = onNameChange,
                    placeholder = { Text("Your name (optional)") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                    ),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Leave blank to continue as $DEFAULT_OWNER_NAME.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DueRadarVisual() {
    val pulse = rememberInfiniteTransition(label = "radarPulse")
    val ring = pulse.animateFloat(
        initialValue = 0.2f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2100, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "r",
    )
    val primary = MaterialTheme.colorScheme.primary

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Spacer(
            Modifier
                .fillMaxWidth(0.9f)
                .height(160.dp)
                .drawWithCache {
                    val arcPath = Path().apply {
                        moveTo(0f, size.height * 0.72f)
                        cubicTo(size.width * 0.32f, size.height * 0.18f, size.width * 0.68f, size.height * 0.18f, size.width, size.height * 0.56f)
                    }
                    val arcColor = primary.copy(alpha = 0.22f)
                    val arcStroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                    val nodeCenter = Offset(size.width * 0.74f, size.height * 0.34f)
                    val baseR = 14.dp.toPx()
                    val deltaR = 26.dp.toPx()
                    val dotR = 7.dp.toPx()
                    onDrawBehind {
                        val r = ring.value
                        drawPath(arcPath, color = arcColor, style = arcStroke)
                        drawCircle(primary.copy(alpha = (1f - r) * 0.35f), radius = baseR + r * deltaR, center = nodeCenter)
                        drawCircle(primary, radius = dotR, center = nodeCenter)
                    }
                },
        )

        VaultCardContainer(
            shape = MaterialTheme.shapes.large,
            borderColor = primary.copy(alpha = 0.32f),
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .offset(y = 26.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Alarm, null, tint = primary, modifier = Modifier.size(22.dp))
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Amazon Pay due in 3 days", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                    Text("₹1,400 · ICICI Bank •• 4821", style = MaterialTheme.typography.bodySmall.tabular, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                UrgencyBadge("Custom time", UrgencyLevel.Good)
            }
        }
    }
}

@Composable
private fun RemindersPage(prefs: Prefs) {
    val context = LocalContext.current
    val inspection = LocalInspectionMode.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val notif = remember(tick, inspection) { inspection || Notifications.enabled(context) }
    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

    OnboardingStage(
        visual = { DueRadarVisual() },
        kicker = "Due Reminders",
        headline = "Never pay a\nlate fee again.",
        caption = "We will remind you at the exact time you choose.",
    ) {
        PermissionCapsule(
            icon = Icons.Outlined.NotificationsNone,
            allowed = notif,
        ) {
            val canAsk = Build.VERSION.SDK_INT >= 33 && !prefs.askedNotifications &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            if (canAsk) {
                prefs.askedNotifications = true
                askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                openSystemSettings(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
        }
    }
}

@Composable
private fun PermissionCapsule(
    icon: ImageVector,
    allowed: Boolean,
    onAllow: () -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val border by animateColorAsState(
        if (allowed) Good.copy(alpha = 0.40f)
        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        label = "permBorder",
    )
    VaultCardContainer(
        shape = MaterialTheme.shapes.large,
        borderColor = border,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (allowed) Good.copy(alpha = 0.16f) else primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (allowed) Icons.Filled.Check else icon, null, tint = if (allowed) Good else primary, modifier = Modifier.size(19.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Bill notifications", style = MaterialTheme.typography.titleSmall)
                Text("Pick your own reminder time per card or for all cards", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (allowed) {
                UrgencyBadge("Ready", UrgencyLevel.Good)
            } else {
                Button(
                    onClick = onAllow,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("Enable", style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}

@Composable
internal fun BlueprintCardStage(
    modifier: Modifier = Modifier,
    badgeText: String = "",
    onClick: (() -> Unit)? = null,
) {
    val shimmer = rememberInfiniteTransition(label = "scannerBeam")
    val beamPos by shimmer.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "beam",
    )
    val pulse by shimmer.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse",
    )

    val primary = MaterialTheme.colorScheme.primary
    val cardShape = RoundedCornerShape(18.dp)

    Box(
        modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Angled translucent silhouette frame behind for 3D depth
        Box(
            Modifier
                .width(268.dp)
                .aspectRatio(CARD_RATIO)
                .graphicsLayer {
                    rotationZ = 3f
                    translationY = 6.dp.toPx()
                }
                .clip(cardShape)
                .background(primary.copy(alpha = 0.08f))
                .border(1.dp, primary.copy(alpha = 0.22f), cardShape),
        )

        // Combined Card Viewfinder + Camera Scanner Stage
        Box(
            Modifier
                .width(280.dp)
                .aspectRatio(CARD_RATIO)
                .shadow(22.dp, cardShape, ambientColor = primary.copy(alpha = 0.35f), spotColor = primary.copy(alpha = 0.25f))
                .clip(cardShape)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .background(Color(0xFF14161E))
                .drawBehind {
                    // Vertical Scanning Laser Beam Line
                    val y = beamPos * size.height
                    drawRect(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                primary.copy(alpha = 0.12f),
                                primary.copy(alpha = 0.85f),
                                primary.copy(alpha = 0.12f),
                                Color.Transparent,
                            ),
                            startY = y - 20.dp.toPx(),
                            endY = y + 20.dp.toPx(),
                        ),
                    )
                    // Laser Beam Core Line
                    drawLine(
                        color = primary,
                        start = Offset(16.dp.toPx(), y),
                        end = Offset(size.width - 16.dp.toPx(), y),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )

                    // Four Corner Camera Target Reticles [ ]
                    val rLen = 22.dp.toPx()
                    val pad = 14.dp.toPx()
                    val st = 2.5.dp.toPx()
                    val c = primary

                    // Top-Left ┌
                    drawLine(c, Offset(pad, pad), Offset(pad + rLen, pad), st, StrokeCap.Round)
                    drawLine(c, Offset(pad, pad), Offset(pad, pad + rLen), st, StrokeCap.Round)

                    // Top-Right ┐
                    drawLine(c, Offset(size.width - pad, pad), Offset(size.width - pad - rLen, pad), st, StrokeCap.Round)
                    drawLine(c, Offset(size.width - pad, pad), Offset(size.width - pad, pad + rLen), st, StrokeCap.Round)

                    // Bottom-Left └
                    drawLine(c, Offset(pad, size.height - pad), Offset(pad + rLen, size.height - pad), st, StrokeCap.Round)
                    drawLine(c, Offset(pad, size.height - pad), Offset(pad, size.height - pad - rLen), st, StrokeCap.Round)

                    // Bottom-Right ┘
                    drawLine(c, Offset(size.width - pad, size.height - pad), Offset(size.width - pad - rLen, size.height - pad), st, StrokeCap.Round)
                    drawLine(c, Offset(size.width - pad, size.height - pad), Offset(size.width - pad, size.height - pad - rLen), st, StrokeCap.Round)
                }
                .border(1.2.dp, primary.copy(alpha = 0.45f), cardShape)
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Pulsing Scanner Focus Lens
                Box(
                    Modifier
                        .graphicsLayer {
                            scaleX = pulse
                            scaleY = pulse
                        }
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(primary.copy(alpha = 0.16f))
                        .border(1.5.dp, primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.DocumentScanner,
                        contentDescription = "Scan Card",
                        tint = primary,
                        modifier = Modifier.size(26.dp),
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = primary.copy(alpha = 0.16f),
                    contentColor = primary,
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            Icons.Outlined.PhotoCamera,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            "SCAN OR ADD CARD",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 1.2.sp),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FirstCardPage(onAdd: (String?) -> Unit, onRestore: () -> Unit) {
    OnboardingStage(
        visual = { BlueprintCardStage(onClick = { onAdd("scan") }) },
        kicker = "Get started",
        headline = "Add your\nfirst card.",
        caption = "Scan, import a statement PDF, tap NFC, or enter manually.",
    ) {
        CardLaunchpadDock(onAdd)
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onRestore, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Icon(Icons.Outlined.CloudDownload, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Restore from a backup", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun CardLaunchpadDock(onAdd: (String?) -> Unit) {
    val nfc = nfcAvailable()
    val primary = MaterialTheme.colorScheme.primary

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Primary Launchpad CTA: Scan card
            Button(
                onClick = { onAdd("scan") },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                contentPadding = PaddingValues(vertical = 14.dp, horizontal = 20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(8.dp, CircleShape, ambientColor = primary.copy(alpha = 0.3f)),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        Icons.Outlined.PhotoCamera,
                        contentDescription = "Scan card",
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Scan card",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    )
                }
            }

            // Grid row: Tap NFC and Type details
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (nfc) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        onClick = { onAdd("tap") },
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            Modifier.padding(vertical = 10.dp, horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                Icons.Outlined.Contactless,
                                contentDescription = "Tap NFC",
                                tint = primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Tap NFC",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onAdd(null) },
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        Modifier.padding(vertical = 10.dp, horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            Icons.Outlined.Edit,
                            contentDescription = "Type details",
                            tint = primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Type details",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun OnboardingScreenPreview() {
    CardsTheme {
        OnboardingScreen(prefs = Prefs(LocalContext.current), onExit = {})
    }
}
