package com.devanandsb.ccmanager.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

object Money {
    /** Indian digit grouping: 125000_50 paise -> "₹1,25,000.50". Always retains exact float/paise values. */
    fun inr(paise: Long, withPaise: Boolean = true): String {
        val neg = paise < 0L
        val a = if (paise == Long.MIN_VALUE) Long.MAX_VALUE else abs(paise)
        val rupees = (a / 100).toString()
        val grouped = if (rupees.length <= 3) rupees else {
            var rest = rupees.dropLast(3)
            val parts = ArrayDeque<String>()
            while (rest.length > 2) {
                parts.addFirst(rest.takeLast(2)); rest = rest.dropLast(2)
            }
            if (rest.isNotEmpty()) parts.addFirst(rest)
            parts.joinToString(",") + "," + rupees.takeLast(3)
        }
        val frac = a % 100
        val tail = if (withPaise) "." + frac.toString().padStart(2, '0') else ""
        val sign = if (neg && (rupees != "0" || tail.isNotEmpty())) "-" else ""
        return sign + "₹" + grouped + tail
    }

    /** "1,25,000.50" -> 12500050. Blank -> 0. Invalid -> null. */
    fun parse(input: String): Long? {
        val t = input.replace(",", "").replace("₹", "").trim()
        if (t.isEmpty()) return 0
        return try {
            t.toBigDecimal().movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
                .takeIf { it >= 0 }
        } catch (_: Exception) {
            null
        }
    }

    fun toInput(paise: Long): String =
        if (paise == 0L) ""
        else BigDecimal(paise).movePointLeft(2).setScale(2, RoundingMode.HALF_UP).toPlainString()
}

object Dates {
    private val short = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val long = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val weekday = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)

    fun short(d: LocalDate): String = d.format(short)
    fun long(d: LocalDate): String = d.format(long)
    fun weekday(d: LocalDate): String = d.format(weekday)

    fun relative(days: Long): String = when {
        days < -1 -> "${-days} days overdue"
        days == -1L -> "1 day overdue"
        days == 0L -> "today"
        days == 1L -> "tomorrow"
        else -> "in $days days"
    }
}

object CardNumbers {
    fun luhnValid(digits: String): Boolean {
        if (digits.length !in 12..19 || digits.any { !it.isDigit() }) return false
        var sum = 0
        digits.reversed().forEachIndexed { i, ch ->
            var d = ch - '0'
            if (i % 2 == 1) { d *= 2; if (d > 9) d -= 9 }
            sum += d
        }
        return sum % 10 == 0
    }

    fun detectNetwork(digits: String): String? {
        if (digits.isEmpty()) return null
        val clean = digits.filter(Char::isDigit)
        if (clean.isEmpty()) return null
        val p2 = clean.take(2).toIntOrNull() ?: -1
        val p3 = clean.take(3).toIntOrNull() ?: -1
        val p4 = clean.take(4).toIntOrNull() ?: -1
        val p6 = clean.take(6).toIntOrNull() ?: -1
        return when {
            clean.startsWith("4") -> "Visa"
            p2 == 34 || p2 == 37 -> "Amex"
            p2 in 51..55 || (p4 in 2221..2720) -> "Mastercard"
            p2 == 36 || p2 in 38..39 || p3 in 300..305 || p4 == 3095 -> "Diners"
            p4 == 6011 || (p6 in 622126..622925) || p3 in 644..649 -> "Discover"
            p2 in 81..89 || p2 == 60 || p2 == 65 || p3 in 508..509 || (p4 in 3560..3569) -> "RuPay"
            p4 in 3528..3589 -> "JCB"
            p2 == 62 -> "UnionPay"
            else -> null
        }
    }

    /** Groups digits for display; Amex is 4-6-5, everything else blocks of 4. */
    fun format(digits: String): String =
        if (digits.length == 15 && (digits.startsWith("34") || digits.startsWith("37")))
            "${digits.substring(0, 4)} ${digits.substring(4, 10)} ${digits.substring(10)}"
        else digits.chunked(4).joinToString(" ")
}

object ReminderTime {
    private val displayFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

    fun hour12(hour24: Int): Int {
        val h = hour24.coerceIn(0, 23) % 12
        return if (h == 0) 12 else h
    }

    fun isPm(hour24: Int): Boolean = hour24.coerceIn(0, 23) >= 12

    fun to24Hour(hour12: Int, isPm: Boolean): Int {
        val h = hour12.coerceIn(1, 12) % 12
        return if (isPm) h + 12 else h
    }

    fun format(hour24: Int, minute: Int): String =
        java.time.LocalTime.of(hour24.coerceIn(0, 23), minute.coerceIn(0, 59)).format(displayFormatter)

    fun pad2(value: Int): String = value.coerceIn(0, 59).toString().padStart(2, '0')
}
