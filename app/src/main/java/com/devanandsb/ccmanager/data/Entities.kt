package com.devanandsb.ccmanager.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** One credit card. Money is integer paise. Nothing sensitive lives here; see [CardSecret]. */
@Entity(tableName = "cards")
data class Card(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val nickname: String,
    val issuer: String,
    val network: String,
    val last4: String,
    val limitPaise: Long = 0,
    val outstandingPaise: Long = 0,
    /** Day of month the statement is generated (1..31, clamped to month length). */
    val statementDay: Int = 1,
    /** Days from statement date to payment due date. */
    val dueOffsetDays: Int = 20,
    val color: Long,
    val pinned: Boolean = false,
    /** Comma-separated days-before-due for reminders, e.g. "5,2,0". */
    val reminderLeads: String = "5,2,0",
    /** Hour of day (0..23) for due-date reminder notifications. */
    @ColumnInfo(defaultValue = "9") val reminderHour: Int = 9,
    /** Minute of hour (0..59) for due-date reminder notifications. */
    @ColumnInfo(defaultValue = "0") val reminderMinute: Int = 0,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    /**
     * Set when the card is archived (closed / deactivated). Archived cards leave the stack, totals and
     * reminders, and new statements aren't matched to them; their history and vault data stay.
     */
    val archivedAt: Long? = null,
    /** "credit", "debit" or "prepaid". Only credit cards have statements, dues and reminders. */
    @ColumnInfo(defaultValue = "credit") val kind: String = CardKind.CREDIT,
    /** Card design: null = auto (matched from bank and nickname), "bank" = bank colours, else an art id. */
    val art: String? = null,
    /**
     * False when a credit card was added without a due date: [statementDay]/[dueOffsetDays] are then only
     * placeholders, so it has no dues or reminders until you set one (or a statement is imported).
     */
    @ColumnInfo(defaultValue = "1") val billingSet: Boolean = true,
    @ColumnInfo(defaultValue = "0") val sortOrder: Long = 0,
    @ColumnInfo(defaultValue = "none") val priority: String = CardPriority.NONE,
    @ColumnInfo(defaultValue = "NULL") val tagId: Long? = null,
    @ColumnInfo(defaultValue = "") val tagIds: String = "",
)

val Card.tagIdList: List<Long>
    get() = buildList {
        tagId?.let { add(it) }
        if (tagIds.isNotBlank()) {
            addAll(tagIds.split(",").mapNotNull { it.trim().toLongOrNull() })
        }
    }.distinct()

fun Card.hasTag(targetTagId: Long): Boolean =
    targetTagId in tagIdList

object CardPriority {
    const val PRIMARY = "primary"
    const val SECONDARY = "secondary"
    const val NONE = "none"
}

object CardKind {
    const val CREDIT = "credit"
    const val DEBIT = "debit"
    const val PREPAID = "prepaid"
    val all = listOf(CREDIT, DEBIT, PREPAID)
    fun label(kind: String) = when (kind) { DEBIT -> "Debit"; PREPAID -> "Prepaid"; else -> "Credit" }
}

val Card.isCredit: Boolean get() = kind == CardKind.CREDIT

/** A credit card whose cycle is known: only these have dues, totals and reminders. */
val Card.hasDues: Boolean get() = isCredit && billingSet

/** Per-field AES-GCM blobs (iv || ciphertext), each under its own auth-bound Keystore key. */
@Entity(
    tableName = "card_secrets",
    foreignKeys = [ForeignKey(Card::class, ["id"], ["cardId"], onDelete = ForeignKey.CASCADE)],
)
class CardSecret(
    @PrimaryKey val cardId: Long,
    val numberEnc: ByteArray?,
    val expiryEnc: ByteArray?,
    val cvvEnc: ByteArray?,
    val holderEnc: ByteArray?,
)

/** One parsed statement. [fileHash] and [sourceMsgId] make import idempotent. */
@Entity(
    tableName = "statements",
    foreignKeys = [ForeignKey(Card::class, ["id"], ["cardId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("cardId"), Index(value = ["fileHash"], unique = true)],
)
data class Statement(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cardId: Long,
    val statementEpochDay: Long,
    val periodStartEpochDay: Long?,
    val dueEpochDay: Long?,
    val totalDuePaise: Long?,
    val minDuePaise: Long?,
    val openingPaise: Long?,
    val debitsPaise: Long,
    val creditsPaise: Long,
    /** "ok" or "needs_review". */
    val status: String,
    /** Human-readable reason when [status] is needs_review. */
    val note: String = "",
    val sourceMsgId: String,
    val fileHash: String,
    val parser: String,
    /** Extracted PDF text, kept (inside the encrypted DB) so statements can be re-parsed offline. */
    val rawText: String,
    val importedAt: Long = System.currentTimeMillis(),
    /** Reward points balance after this statement, if the statement shows one. */
    val rewardPointsBalance: Long? = null,
    /** Points earned in this cycle. */
    val rewardPointsEarned: Long? = null,
    /** Cashback credited or earned in this cycle. */
    val cashbackPaise: Long? = null,
    /** What the issuer calls its points ("points", "monies", ...). */
    val rewardUnit: String? = null,
    /** Total credit limit printed on the statement; the newest one updates the card. */
    val creditLimitPaise: Long? = null,
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(Card::class, ["id"], ["cardId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Statement::class, ["id"], ["statementId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("cardId"), Index("statementId"), Index("epochDay"), Index(value = ["dedupeKey"], unique = true)],
)
data class Txn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cardId: Long,
    val statementId: Long?,
    val epochDay: Long,
    val merchant: String,
    val amountPaise: Long,
    val isCredit: Boolean,
    val categoryId: Long?,
    val reference: String = "",
    val dedupeKey: String,
    /** spend, payment, refund, cashback or fee. Only spend and fee count as spending. See [com.devanandsb.ccmanager.ingest.TxnKind]. */
    @ColumnInfo(defaultValue = "spend") val kind: String = "spend",
    /** Your own note on this line. */
    @ColumnInfo(defaultValue = "") val note: String = "",
    /** Original SMS or notification message from which this alert transaction was parsed. */
    @ColumnInfo(defaultValue = "") val sourceText: String = "",
)

@Entity(tableName = "categories")
data class Category(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val color: Long,
)

/** Merchant substring -> category. Higher priority wins; user edits get a high priority. */
@Entity(
    tableName = "category_rules",
    foreignKeys = [ForeignKey(Category::class, ["id"], ["categoryId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("categoryId")],
)
data class CategoryRule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val categoryId: Long,
    val pattern: String,
    val priority: Int,
)

/** IMAP account row (supports multiple Gmail/IMAP accounts). Password uses non-auth Keystore for background sync; PDF profile uses hardware auth-bound ProfileCrypt when device lock is enabled. */
@Entity(tableName = "mail_source")
class MailSource(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val host: String = "imap.gmail.com",
    val port: Int = 993,
    val user: String = "",
    val passwordEnc: ByteArray? = null,
    /** Extra sender substrings, comma-separated, on top of the built-in issuer list. */
    val extraSenders: String = "",
    /** JSON of the PDF-password profile (name, DOB, PAN, mobile, custom templates), encrypted. */
    val profileEnc: ByteArray? = null,
    val lookbackDays: Int = 120,
    val lastSyncAt: Long = 0,
    val lastResult: String = "",
)

/** Every mail attachment we looked at, so failures are visible and nothing is retried forever. */
@Entity(tableName = "import_log")
data class ImportLog(
    @PrimaryKey val key: String,
    val msgId: String,
    val subject: String,
    val sender: String,
    val receivedAt: Long,
    /** imported, needs_review, locked, unmatched, unparsed, duplicate, error */
    val outcome: String,
    val detail: String,
    val statementId: Long? = null,
    val at: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "payments",
    foreignKeys = [ForeignKey(Card::class, ["id"], ["cardId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("cardId")],
)
data class Payment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cardId: Long,
    /** The due date (epoch day) of the cycle this payment settles. */
    val dueEpochDay: Long,
    val paidOnEpochDay: Long,
    val amountPaise: Long,
)

/**
 * A statement PDF we couldn't finish (locked, or no matching card), kept inside the encrypted DB so it
 * can be fixed on the phone without fetching the email again. Dropped once imported.
 */
@Entity(tableName = "pending_pdfs")
class PendingPdf(
    @PrimaryKey val key: String,
    val fileName: String,
    val bytes: ByteArray,
)
/**
 * A cardholder name you've used, offered as a suggestion when adding cards. Kept in the (SQLCipher-encrypted)
 * database rather than the vault, so suggesting one never needs a fingerprint.
 */
@Entity(tableName = "holder_names")
data class HolderName(
    /** Uppercase, trimmed, single-spaced: see [normalise]. */
    @PrimaryKey val name: String,
    val lastUsed: Long,
    /** Cards saved with this name; 0 for one only added from the picker. */
    val uses: Int,
) {
    companion object {
        fun normalise(name: String) = name.trim().replace(Regex("\\s+"), " ").uppercase()
    }
}

/** "Statements from this sender go to this card", learned when you pick a card for an unmatched email. */
@Entity(
    tableName = "sender_cards",
    foreignKeys = [ForeignKey(Card::class, ["id"], ["cardId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("cardId")],
)
data class SenderCard(
    @PrimaryKey val sender: String,
    val cardId: Long,
)

@Entity(tableName = "card_tags")
data class CardTag(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val color: Long = 0xFF795926,
    @ColumnInfo(defaultValue = "tag") val icon: String = "tag",
)
