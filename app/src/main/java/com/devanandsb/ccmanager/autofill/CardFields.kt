package com.devanandsb.ccmanager.autofill

import android.app.assist.AssistStructure
import android.os.Build
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import com.devanandsb.ccmanager.security.SecretDraft
import com.devanandsb.ccmanager.security.SensitiveDraft
import java.nio.CharBuffer

/** Which part of a card a checkout field wants. */
enum class Role { NUMBER, EXPIRY, MONTH, YEAR, CVV, NAME }

class Field(val id: AutofillId, val role: Role, val isList: Boolean, val options: List<String>, val maxLength: Int?)

internal data class InspectNode<T>(
    val id: T?,
    val autofillType: Int,
    val visibility: Int,
    val width: Int,
    val height: Int,
    val autofillHints: List<String>,
    val htmlAttributes: List<Pair<String, String>>,
    val idEntry: String?,
    val maxLength: Int?,
    val autofillOptions: List<String>,
    val children: List<InspectNode<T>> = emptyList(),
)

internal data class DetectedField<T>(
    val id: T,
    val role: Role,
    val isList: Boolean,
    val options: List<String>,
    val maxLength: Int?,
)

/**
 * Finds card fields in the focused window only: declared autofill hints first, then explicit
 * HTML `autocomplete` / `name` / `id` attributes and native `idEntry`. Rejects invisible,
 * zero/1-pixel, background-window, and loosely labelled fields to prevent autofill phishing.
 */
object CardFields {
    private val patterns = listOf(
        // Order matters: month/year before the generic expiry pattern.
        Role.MONTH to Regex("cc-?exp-?month|exp(iry|iration)?[-_ ]?(month|mm)\\b|creditcardexpirationmonth|card[-_ ]?month", RegexOption.IGNORE_CASE),
        Role.YEAR to Regex("cc-?exp-?year|exp(iry|iration)?[-_ ]?(year|yy)\\b|creditcardexpirationyear|card[-_ ]?year", RegexOption.IGNORE_CASE),
        Role.EXPIRY to Regex("cc-?exp|expir|exp[-_ ]?date|valid.?(thru|till|through)|creditcardexpirationdate", RegexOption.IGNORE_CASE),
        Role.CVV to Regex("cvv|cvc|csc|cc-?csc|security[-_ ]?code|card[-_ ]?verification|creditcardsecuritycode", RegexOption.IGNORE_CASE),
        Role.NAME to Regex("cc-?name|name[-_ ]?on[-_ ]?card|card[-_ ]?holder|cardholder|holder[-_ ]?name", RegexOption.IGNORE_CASE),
        Role.NUMBER to Regex("cc-?number|card[-_ ]?(number|no\\b|num)|cardnumber|ccnum|creditcardnumber", RegexOption.IGNORE_CASE),
    )

    private val STRUCTURED_HTML_ATTRS = setOf("autocomplete", "name", "id")

    fun find(structure: AssistStructure): List<Field> {
        if (structure.windowNodeCount <= 0) return emptyList()
        val focusedRoot = structure.getWindowNodeAt(structure.windowNodeCount - 1).rootViewNode
        return findInWindows(listOf(toInspectNode(focusedRoot))).map {
            Field(it.id, it.role, it.isList, it.options, it.maxLength)
        }
    }

    private fun toInspectNode(node: AssistStructure.ViewNode): InspectNode<AutofillId> {
        val attrs = node.htmlInfo?.attributes.orEmpty().mapNotNull { pair ->
            pair.first?.let { key -> key to pair.second.orEmpty() }
        }
        val max = attrs.firstOrNull { it.first.equals("maxlength", true) }?.second?.toIntOrNull()
            ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.maxTextLength.takeIf { it > 0 } else null
        val children = if (node.visibility == View.VISIBLE && node.childCount > 0) {
            List(node.childCount) { i -> toInspectNode(node.getChildAt(i)) }
        } else {
            emptyList()
        }
        return InspectNode(
            id = node.autofillId,
            autofillType = node.autofillType,
            visibility = node.visibility,
            width = node.width,
            height = node.height,
            autofillHints = node.autofillHints?.toList().orEmpty(),
            htmlAttributes = attrs,
            idEntry = node.idEntry,
            maxLength = max,
            autofillOptions = node.autofillOptions?.map { it.toString() }.orEmpty(),
            children = children,
        )
    }

    internal fun <T> findInWindows(windows: List<InspectNode<T>>): List<DetectedField<T>> {
        if (windows.isEmpty()) return emptyList()
        val out = mutableListOf<DetectedField<T>>()
        // Inspect only the focused (topmost/last) window; never leak across background or overlay windows.
        walk(windows.last(), out)
        val unique = out.distinctBy { it.role }
        return if (unique.any { it.role == Role.NUMBER }) unique else emptyList()
    }

    private fun <T> walk(node: InspectNode<T>, out: MutableList<DetectedField<T>>) {
        if (node.visibility != View.VISIBLE) return
        val id = node.id
        if (id != null && (node.autofillType == View.AUTOFILL_TYPE_TEXT || node.autofillType == View.AUTOFILL_TYPE_LIST)) {
            if (!isHiddenOrTinyInput(node)) {
                role(node)?.let { r ->
                    out += DetectedField(
                        id = id,
                        role = r,
                        isList = node.autofillType == View.AUTOFILL_TYPE_LIST,
                        options = node.autofillOptions,
                        maxLength = node.maxLength,
                    )
                }
            }
        }
        for (child in node.children) walk(child, out)
    }

    private fun <T> isHiddenOrTinyInput(node: InspectNode<T>): Boolean {
        if (node.width <= 1 || node.height <= 1) return true
        for ((k, v) in node.htmlAttributes) {
            if (k.equals("type", true) && v.equals("hidden", true)) return true
            if ((k.equals("width", true) || k.equals("height", true)) && (v.toIntOrNull()?.let { it <= 1 } == true)) {
                return true
            }
        }
        return false
    }

    private fun <T> role(node: InspectNode<T>): Role? {
        node.autofillHints.forEach { h ->
            when (h) {
                View.AUTOFILL_HINT_CREDIT_CARD_NUMBER -> return Role.NUMBER
                View.AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_DATE -> return Role.EXPIRY
                View.AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_MONTH -> return Role.MONTH
                View.AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_YEAR -> return Role.YEAR
                View.AUTOFILL_HINT_CREDIT_CARD_SECURITY_CODE -> return Role.CVV
            }
        }
        val html = node.htmlAttributes
            .filter { it.first.lowercase() in STRUCTURED_HTML_ATTRS }
            .joinToString(" ") { it.second }
        val structuredText = listOfNotNull(
            node.autofillHints.takeIf { it.isNotEmpty() }?.joinToString(" "),
            html.takeIf { it.isNotBlank() },
            node.idEntry,
        ).joinToString(" ")
        if (structuredText.isBlank()) return null
        return patterns.firstOrNull { it.second.containsMatchIn(structuredText) }?.first
    }

    /** The value to put in [f] for this card from a wipeable [SensitiveDraft], or null when absent. */
    fun value(f: Field, d: SensitiveDraft): AutofillValue? {
        val expiryStr = if (d.expiry.isNotEmpty()) String(d.expiry) else ""
        val mm = expiryStr.substringBefore('/', "").takeIf { it.length == 2 && (it.toIntOrNull() ?: 0) in 1..12 }
        val yy = expiryStr.substringAfter('/', "").takeIf { it.length == 2 }
        if (f.role == Role.NUMBER) {
            var count = 0
            for (c in d.number) if (c.isDigit()) count++
            if (count == 0) return null
            val digits = CharArray(count)
            var idx = 0
            for (c in d.number) if (c.isDigit()) digits[idx++] = c
            return try {
                if (!f.isList) {
                    AutofillValue.forText(CharBuffer.wrap(digits))
                } else {
                    val text = String(digits)
                    val optIdx = f.options.indexOfFirst { it == text }
                    if (optIdx >= 0) AutofillValue.forList(optIdx) else null
                }
            } finally {
                digits.fill('\u0000')
            }
        }
        if (f.role == Role.CVV) {
            if (d.cvv.isEmpty() || d.cvv.all { it == '\u0000' || it.isWhitespace() }) return null
            return if (!f.isList) {
                AutofillValue.forText(CharBuffer.wrap(d.cvv))
            } else {
                val text = String(d.cvv)
                val optIdx = f.options.indexOfFirst { it == text }
                if (optIdx >= 0) AutofillValue.forList(optIdx) else null
            }
        }
        val text: String = when (f.role) {
            Role.NAME -> if (d.holder.isNotEmpty()) String(d.holder) else ""
            Role.EXPIRY -> if (mm == null || yy == null) "" else if ((f.maxLength ?: 5) >= 7) "$mm/20$yy" else "$mm/$yy"
            Role.MONTH -> mm.orEmpty()
            Role.YEAR -> yy?.let { if ((f.maxLength ?: 4) == 2) it else "20$it" }.orEmpty()
            else -> ""
        }
        if (text.isBlank()) return null
        if (!f.isList) return AutofillValue.forText(text)
        val idx = f.options.indexOfFirst { o ->
            val digits = o.filter(Char::isDigit)
            when (f.role) {
                Role.MONTH -> digits.toIntOrNull() == text.toIntOrNull() ||
                    mm?.toIntOrNull()?.takeIf { it in 1..12 }?.let { m -> o.trim().startsWith(java.time.Month.of(m).name.take(3), true) } == true
                Role.YEAR -> digits.isNotEmpty() && digits.takeLast(2) == text.takeLast(2)
                else -> o == text
            }
        }
        return if (idx >= 0) AutofillValue.forList(idx) else null
    }

    /** The value to put in [f] for this card, or null when we don't have that detail. */
    fun value(f: Field, d: SecretDraft): AutofillValue? {
        val sensitive = d.toSensitiveDraft()
        return try {
            value(f, sensitive)
        } finally {
            sensitive.wipe()
        }
    }
}
