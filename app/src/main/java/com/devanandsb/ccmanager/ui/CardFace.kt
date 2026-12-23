package com.devanandsb.ccmanager.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Contactless
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import com.devanandsb.ccmanager.data.Card
import com.devanandsb.ccmanager.data.CardKind
import com.devanandsb.ccmanager.data.CardPriority
import com.devanandsb.ccmanager.data.hasDues
import com.devanandsb.ccmanager.data.isCredit
import com.devanandsb.ccmanager.domain.CardWithDue
import com.devanandsb.ccmanager.domain.Dates
import com.devanandsb.ccmanager.domain.DueInfo
import com.devanandsb.ccmanager.domain.Money
import java.time.LocalDate

const val CARD_RATIO = 1.586f
val CardShape = RoundedCornerShape(20.dp)

private const val VIBRANCE = 0.24f

fun Modifier.cardBackground(color: Long, seed: Long): Modifier = drawWithCache(CardBackground(color, seed))

private fun cardTone(hue: Float, sat: Float, light: Float) = Color(
    ColorUtils.HSLToColor(
        floatArrayOf(((hue % 360f) + 360f) % 360f, sat.coerceIn(0f, 1f), light.coerceIn(0f, 1f)),
    ),
)

private fun cardHsl(color: Long): FloatArray =
    FloatArray(3).also { ColorUtils.colorToHSL(color.toInt(), it) }

fun cardBase(color: Long): Color {
    val (h, s, l) = cardHsl(color)
    return cardTone(h, (s + VIBRANCE * 0.35f).coerceAtMost(0.88f), l + VIBRANCE * 0.03f)
}

fun cardInk(color: Long): Color = if (cardBase(color).luminance() > 0.24f) Color(0xFF14161B) else Color.White

/**
 * Refined Wallet-style satin anodized gradient for cards without bespoke art:
 * clean directional depth, gentle corner ambient glow, and subtle hairline warmth.
 */
private data class CardBackground(val color: Long, val seed: Long) : (CacheDrawScope) -> DrawResult {
    override fun invoke(scope: CacheDrawScope): DrawResult = with(scope) { build() }

    private fun CacheDrawScope.build(): DrawResult {
        val (h, s, l) = cardHsl(color)
        val sat = (s + VIBRANCE * 0.35f).coerceAtMost(0.86f)
        val topLeft = cardTone(h - 6f, (sat * 0.92f), (l + 0.09f).coerceAtMost(0.92f))
        val mid = cardTone(h, sat, l)
        val bottomRight = cardTone(h + 10f, (sat * 1.04f).coerceAtMost(0.92f), (l - 0.14f).coerceAtLeast(0.06f))
        val glowColor = cardTone(h + 24f, (sat + 0.12f).coerceAtMost(0.95f), (l + 0.24f).coerceAtMost(0.90f))
        val softCool = cardTone(h - 26f, (sat * 0.8f), (l + 0.16f).coerceAtMost(0.88f))

        val w = size.width
        val hgt = size.height
        val shift = ((seed and 0x7L).toFloat() / 7f) * 0.18f

        val baseBrush = Brush.linearGradient(
            colors = listOf(topLeft, mid, bottomRight),
            start = Offset.Zero,
            end = Offset(w, hgt),
        )
        val topGlowCenter = Offset(w * (0.76f + shift * 0.4f), hgt * 0.12f)
        val topGlowRadius = w * 0.72f
        val topGlow = Brush.radialGradient(
            colors = listOf(glowColor.copy(alpha = 0.42f), Color.Transparent),
            center = topGlowCenter,
            radius = topGlowRadius,
        )
        val bottomGlowCenter = Offset(w * (0.14f + shift * 0.3f), hgt * 0.96f)
        val bottomGlowRadius = w * 0.65f
        val bottomGlow = Brush.radialGradient(
            colors = listOf(softCool.copy(alpha = 0.28f), Color.Transparent),
            center = bottomGlowCenter,
            radius = bottomGlowRadius,
        )

        return onDrawBehind {
            drawRect(baseBrush)
            drawCircle(topGlow, radius = topGlowRadius, center = topGlowCenter)
            drawCircle(bottomGlow, radius = bottomGlowRadius, center = bottomGlowCenter)
        }
    }
}

private val CardBadgeTextStyle = TextStyle(fontFamily = InstrumentSans, fontSize = 11.sp, fontWeight = FontWeight.SemiBold).tabular
private val CardTitleTextStyle = TextStyle(fontFamily = Mulish, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
private val CardSubtitleTextStyle = TextStyle(fontFamily = InstrumentSans, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
private val CardRoleTextStyle = TextStyle(fontFamily = InstrumentSans, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp)
private val CardNumberTextStyle = TextStyle(fontFamily = SourceCodePro, fontSize = 13.5.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold).tabular
private val CardLabelTextStyle = TextStyle(fontFamily = InstrumentSans, fontSize = 9.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold)
private val CardAmountTextStyle = TextStyle(fontFamily = Mulish, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp).tabular
private val CardDueDateTextStyle = TextStyle(fontFamily = Mulish, fontSize = 14.sp, fontWeight = FontWeight.Bold).tabular
private val CardKindTextStyle = TextStyle(fontFamily = InstrumentSans, fontSize = 10.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold)

private val CardDarkFinishBrush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = 0.08f),
    0.35f to Color.Transparent,
    1f to Color.Black.copy(alpha = 0.22f),
)
private val CardLightFinishBrush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = 0.22f),
    0.40f to Color.Transparent,
    1f to Color.Black.copy(alpha = 0.06f),
)
private val CardChipGoldBrush = Brush.linearGradient(
    listOf(Color(0xFFF3E2AF), Color(0xFFCDA856), Color(0xFFEDD68E), Color(0xFFB38B3A)),
)
private val CardChipPlatinumBrush = Brush.linearGradient(
    listOf(Color(0xFFE9ECF2), Color(0xFFB8C0CC), Color(0xFFDDE2EA), Color(0xFF969FAD)),
)

data class BadgeStyle(val text: String, val bg: Color, val fg: Color)

private val CardRed = Color(0xFFFF453A)
private val CardAmber = Color(0xFFFFB340)
private val CardGreen = Color(0xFF34D399)

fun dueBadge(cw: CardWithDue): BadgeStyle {
    val d = cw.due
    val reallyPaid = d.lastCyclePaid && cw.card.outstandingPaise <= 0L
    return when {
        d.overdue -> BadgeStyle(if (d.daysLeft == -1L) "Overdue 1d" else "Overdue ${-d.daysLeft}d", CardRed, Color.White)
        reallyPaid -> BadgeStyle("Paid", CardGreen.copy(alpha = 0.20f), Color.White)
        d.daysLeft == 0L -> BadgeStyle("Due today", CardRed, Color.White)
        d.daysLeft <= 2 -> BadgeStyle("Due in ${d.daysLeft}d", CardRed, Color.White)
        d.daysLeft <= 5 -> BadgeStyle("Due in ${d.daysLeft}d", CardAmber, Color(0xFF231600))
        else -> BadgeStyle("Due in ${d.daysLeft}d", Color.White.copy(alpha = 0.18f), Color.White)
    }
}

private fun dueDotColor(cw: CardWithDue): Color {
    val d = cw.due
    val reallyPaid = d.lastCyclePaid && cw.card.outstandingPaise <= 0L
    return when {
        d.overdue || d.daysLeft <= 2 -> Color.White
        reallyPaid -> CardGreen
        d.daysLeft <= 5 -> Color(0xFF6B3B00)
        else -> Color.White.copy(alpha = 0.85f)
    }
}

@Composable
fun DueBadge(cw: CardWithDue, ink: Color = Color.White) {
    val d = cw.due
    val reallyPaid = d.lastCyclePaid && cw.card.outstandingPaise <= 0L
    val isUrgent = d.overdue || d.daysLeft <= 2
    val isWarn = !isUrgent && !reallyPaid && d.daysLeft <= 5
    var s = dueBadge(cw)
    if (ink != Color.White && !isUrgent && !isWarn) {
        s = if (reallyPaid) {
            s.copy(bg = Color(0xFF0E7C47).copy(alpha = 0.14f), fg = Color(0xFF064E2B))
        } else {
            s.copy(bg = ink.copy(alpha = 0.11f), fg = ink)
        }
    }
    val dot = when {
        ink != Color.White && reallyPaid -> Color(0xFF0E7C47)
        ink != Color.White && !isUrgent && !isWarn -> ink.copy(alpha = 0.70f)
        else -> dueDotColor(cw)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .clip(CircleShape)
            .background(s.bg)
            .border(0.6.dp, s.fg.copy(alpha = if (isUrgent || isWarn) 0.18f else 0.16f), CircleShape)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Box(
            Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(dot),
        )
        Text(
            s.text,
            color = s.fg,
            style = CardBadgeTextStyle,
            maxLines = 1,
        )
    }
}

@Composable
fun CardFace(cw: CardWithDue, modifier: Modifier = Modifier, ownShadow: Boolean = true, totalCardsCount: Int = 2) {
    val c = cw.card
    val isDarkTheme = LocalIsDark.current
    val onCard = remember(c.color, c.art, c.issuer, c.nickname) { cardInkFor(c) }
    val isLightSurface = onCard != Color.White
    val dim = remember(onCard, isLightSurface) {
        onCard.copy(alpha = if (isLightSurface) 0.64f else 0.70f)
    }
    val dividerColor = remember(onCard, isLightSurface) {
        onCard.copy(alpha = if (isLightSurface) 0.14f else 0.20f)
    }
    val specularRim = remember(isLightSurface, isDarkTheme) {
        Brush.linearGradient(
            colors = if (isLightSurface) {
                listOf(
                    Color.Black.copy(alpha = 0.10f),
                    Color.White.copy(alpha = 0.55f),
                    Color.Black.copy(alpha = 0.08f),
                )
            } else {
                listOf(
                    Color.White.copy(alpha = if (isDarkTheme) 0.28f else 0.22f),
                    Color.White.copy(alpha = 0.06f),
                    Color.White.copy(alpha = 0.14f),
                )
            },
        )
    }
    val shadowAmbient = if (isDarkTheme) Color.Black.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.16f)
    val shadowSpot = if (isDarkTheme) Color.Black.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.22f)
    val showRole = totalCardsCount > 1 &&
        (c.priority == CardPriority.PRIMARY || c.priority == CardPriority.SECONDARY)
    val roleLabel = if (c.priority == CardPriority.PRIMARY) "Primary" else "Secondary"

    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(CARD_RATIO)
            .then(
                if (ownShadow) {
                    Modifier.shadow(12.dp, CardShape, ambientColor = shadowAmbient, spotColor = shadowSpot)
                } else {
                    Modifier
                },
            )
            .clip(CardShape)
            .border(0.75.dp, specularRim, CardShape)
            .semantics {
                contentDescription = "${c.issuer} ${c.nickname}, ending ${c.last4}, " +
                    if (c.hasDues) "due ${Dates.long(cw.due.dueDate)}, outstanding ${Money.inr(cw.totalUsedPaise)}"
                    else if (c.isCredit) "due date not set, outstanding ${Money.inr(cw.totalUsedPaise)}"
                    else "${CardKind.label(c.kind)} card"
            },
    ) {
        CardSurface(c, Modifier.matchParentSize())
        Box(
            Modifier
                .matchParentSize()
                .background(if (isLightSurface) CardLightFinishBrush else CardDarkFinishBrush),
        )
        CappedFontScale {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 17.dp),
            ) {
                // Zone 1: Identity & Status (Wallet-style clean header, zero duplicate last4)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    BankBadge(c.issuer, size = 32.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            c.nickname,
                            color = onCard,
                            style = CardTitleTextStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                c.issuer,
                                color = dim,
                                style = CardSubtitleTextStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (showRole) {
                                Box(
                                    Modifier
                                        .size(3.dp)
                                        .clip(CircleShape)
                                        .background(dim.copy(alpha = 0.7f)),
                                )
                                Text(
                                    roleLabel,
                                    color = onCard.copy(alpha = 0.85f),
                                    style = CardRoleTextStyle,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (c.hasDues) {
                        DueBadge(cw, onCard)
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Contactless,
                            contentDescription = null,
                            tint = onCard.copy(alpha = 0.55f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                // Zone 2: Hardware Anchor (EMV Chip + Contactless) & Quiet Masked Suffix
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Chip(platinum = isLightSurface)
                        if (c.hasDues) {
                            Icon(
                                imageVector = Icons.Outlined.Contactless,
                                contentDescription = null,
                                tint = onCard.copy(alpha = 0.48f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Text(
                        "••••  ${c.last4}",
                        color = onCard.copy(alpha = 0.92f),
                        style = CardNumberTextStyle,
                        maxLines = 1,
                    )
                }

                Spacer(Modifier.weight(1f))

                // Zone 3: Financial Hierarchy & Network Mark
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    when {
                        c.isCredit && !c.billingSet -> {
                            if (cw.totalUsedPaise > 0L) {
                                MetricBlock("OUTSTANDING", Money.inr(cw.totalUsedPaise), onCard, dim, primary = true)
                            } else {
                                Text(CardKind.label(c.kind).uppercase(), color = dim, style = CardKindTextStyle)
                            }
                        }
                        c.isCredit -> {
                            val isPaid = cw.due.lastCyclePaid && cw.card.outstandingPaise <= 0L
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier.weight(1f, fill = false),
                            ) {
                                if (cw.totalUsedPaise > 0L) {
                                    MetricBlock("OUTSTANDING", Money.inr(cw.totalUsedPaise), onCard, dim, primary = true)
                                    if (!isPaid) {
                                        Box(
                                            Modifier
                                                .width(0.8.dp)
                                                .height(26.dp)
                                                .padding(bottom = 2.dp)
                                                .background(dividerColor),
                                        )
                                        MetricBlock("PAY BY", Dates.short(cw.due.dueDate), onCard, dim, primary = false)
                                    }
                                } else if (!isPaid) {
                                    MetricBlock("PAY BY", Dates.short(cw.due.dueDate), onCard, dim, primary = false)
                                } else {
                                    Text(CardKind.label(c.kind).uppercase(), color = dim, style = CardKindTextStyle)
                                }
                            }
                        }
                        else -> {
                            Text(CardKind.label(c.kind).uppercase(), color = dim, style = CardKindTextStyle)
                        }
                    }

                    Spacer(Modifier.width(10.dp))
                    if (!(c.issuer == "Amex" && c.network == "Amex")) {
                        NetworkMark(c.network, onDark = true, cardInk = onCard)
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricBlock(
    label: String,
    value: String,
    ink: Color,
    dim: Color,
    primary: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, color = dim, style = CardLabelTextStyle, maxLines = 1)
        Text(
            value,
            color = ink,
            style = if (primary) CardAmountTextStyle else CardDueDateTextStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun CappedFontScale(content: @Composable () -> Unit) {
    val d = LocalDensity.current
    if (d.fontScale <= MAX_CARD_FONT_SCALE) content()
    else CompositionLocalProvider(LocalDensity provides Density(d.density, MAX_CARD_FONT_SCALE), content = content)
}

private const val MAX_CARD_FONT_SCALE = 1.15f

@Composable
internal fun Chip(platinum: Boolean = false) {
    val brush = if (platinum) CardChipPlatinumBrush else CardChipGoldBrush
    val borderColor = if (platinum) Color(0x38000000) else Color(0x40000000)
    val lineColor = if (platinum) Color(0x36000000) else Color(0x42000000)
    Box(
        Modifier
            .size(width = 34.dp, height = 25.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(brush)
            .border(0.5.dp, borderColor, RoundedCornerShape(5.dp))
            .drawWithCache {
                val w = size.width
                val h = size.height
                val strokeWidth = 0.85.dp.toPx()
                val stroke = Stroke(strokeWidth)
                val cr = CornerRadius(2.5.dp.toPx())
                val innerTopLeft = Offset(w * 0.28f, h * 0.20f)
                val innerSize = Size(w * 0.44f, h * 0.60f)
                val l1s = Offset(0f, h * 0.38f); val l1e = Offset(w * 0.28f, h * 0.38f)
                val l2s = Offset(0f, h * 0.62f); val l2e = Offset(w * 0.28f, h * 0.62f)
                val r1s = Offset(w * 0.72f, h * 0.38f); val r1e = Offset(w, h * 0.38f)
                val r2s = Offset(w * 0.72f, h * 0.62f); val r2e = Offset(w, h * 0.62f)
                val t1s = Offset(w * 0.50f, 0f); val t1e = Offset(w * 0.50f, h * 0.20f)
                val b1s = Offset(w * 0.50f, h * 0.80f); val b1e = Offset(w * 0.50f, h)
                onDrawBehind {
                    drawRoundRect(lineColor, innerTopLeft, innerSize, cr, style = stroke)
                    drawLine(lineColor, l1s, l1e, strokeWidth)
                    drawLine(lineColor, l2s, l2e, strokeWidth)
                    drawLine(lineColor, r1s, r1e, strokeWidth)
                    drawLine(lineColor, r2s, r2e, strokeWidth)
                    drawLine(lineColor, t1s, t1e, strokeWidth)
                    drawLine(lineColor, b1s, b1e, strokeWidth)
                }
            },
    )
}

val STRIP_HEIGHT = 64.dp

@Preview(name = "CardFace Dark Art", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CardFaceDarkArtPreview() {
    CardsTheme {
        val today = LocalDate.of(2026, 12, 22)
        val cw = CardWithDue(
            card = Card(
                id = 1,
                nickname = "Infinia Metal",
                issuer = "HDFC Bank",
                network = "Visa",
                last4 = "4821",
                limitPaise = 100_000_000L,
                outstandingPaise = 48_320_50L,
                statementDay = 5,
                dueOffsetDays = 20,
                color = 0xFF0A2463,
                priority = CardPriority.PRIMARY,
            ),
            due = DueInfo(today.minusDays(17), today.plusDays(3), 3, false, false),
        )
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            CardFace(cw)
        }
    }
}

@Preview(name = "CardFace Light Art Paid", showBackground = true)
@Composable
private fun CardFaceLightArtPreview() {
    CardsTheme {
        val today = LocalDate.of(2026, 12, 22)
        val cw = CardWithDue(
            card = Card(
                id = 2,
                nickname = "Edge+ Jupiter",
                issuer = "CSB Bank",
                network = "RuPay",
                last4 = "9012",
                limitPaise = 20_000_000L,
                outstandingPaise = 0L,
                statementDay = 1,
                dueOffsetDays = 18,
                color = 0xFFE9EEF5,
                priority = CardPriority.SECONDARY,
            ),
            due = DueInfo(today.minusDays(10), today.plusDays(12), 12, false, true),
        )
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            CardFace(cw)
        }
    }
}

@Preview(name = "CardFace Bank Gradient", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CardFaceBankGradientPreview() {
    CardsTheme {
        val today = LocalDate.of(2026, 12, 22)
        val cw = CardWithDue(
            card = Card(
                id = 3,
                nickname = "Everyday Rewards",
                issuer = "Kotak",
                network = "Mastercard",
                last4 = "3344",
                limitPaise = 30_000_000L,
                outstandingPaise = 12_450_00L,
                statementDay = 15,
                dueOffsetDays = 20,
                color = 0xFF7B1E3A,
                art = BANK_COLOURS,
            ),
            due = DueInfo(today.minusDays(7), today.plusDays(13), 13, false, false),
        )
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            CardFace(cw)
        }
    }
}
