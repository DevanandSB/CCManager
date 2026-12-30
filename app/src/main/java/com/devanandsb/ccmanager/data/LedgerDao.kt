package com.devanandsb.ccmanager.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface LedgerDao {
    // Statements
    @Query("SELECT * FROM statements ORDER BY statementEpochDay DESC")
    fun observeStatements(): Flow<List<Statement>>

    /** Lightweight stream omitting potentially huge extracted PDF rawText from RAM. */
    @Query(
        """
        SELECT id, cardId, statementEpochDay, periodStartEpochDay, dueEpochDay,
               totalDuePaise, minDuePaise, openingPaise, debitsPaise, creditsPaise,
               status, note, sourceMsgId, fileHash, parser, '' AS rawText, importedAt,
               rewardPointsBalance, rewardPointsEarned, cashbackPaise, rewardUnit, creditLimitPaise
        FROM statements
        ORDER BY statementEpochDay DESC
        """,
    )
    fun observeStatementSummaries(): Flow<List<Statement>>

    @Query("SELECT * FROM statements WHERE id = :id")
    fun observeStatement(id: Long): Flow<Statement?>

    @Query("SELECT * FROM statements WHERE id = :id")
    suspend fun statement(id: Long): Statement?

    @Query("SELECT rawText FROM statements WHERE id = :id")
    suspend fun rawText(id: Long): String?

    @Query("SELECT LENGTH(TRIM(rawText)) > 0 FROM statements WHERE id = :id")
    suspend fun hasRawText(id: Long): Boolean

    @Query("SELECT * FROM statements")
    suspend fun statements(): List<Statement>

    @Query("SELECT * FROM statements WHERE fileHash = :hash LIMIT 1")
    suspend fun statementByHash(hash: String): Statement?

    @Query("SELECT MAX(statementEpochDay) FROM statements WHERE cardId = :cardId")
    suspend fun latestStatementEpochDay(cardId: Long): Long?

    @Query("SELECT * FROM statements WHERE cardId = :cardId ORDER BY statementEpochDay DESC LIMIT 1")
    suspend fun latestStatementForCard(cardId: Long): Statement?

    @Insert
    suspend fun insertStatement(s: Statement): Long

    @Update
    suspend fun updateStatement(s: Statement)

    @Query("DELETE FROM statements WHERE id = :id")
    suspend fun deleteStatement(id: Long)

    // Transactions
    @Query("SELECT * FROM transactions ORDER BY epochDay DESC, id DESC")
    fun observeTxns(): Flow<List<Txn>>

    @Query("SELECT * FROM transactions WHERE statementId = :statementId ORDER BY epochDay, id")
    fun observeTxnsFor(statementId: Long): Flow<List<Txn>>

    @Query("SELECT * FROM transactions WHERE statementId = :statementId")
    suspend fun txnsFor(statementId: Long): List<Txn>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun txn(id: Long): Txn?

    /** Ignore on conflict: the unique dedupe key drops lines we already have. Returns -1 for a duplicate. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTxn(t: Txn): Long

    @Update
    suspend fun updateTxn(t: Txn)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteTxn(id: Long)

    @Query("DELETE FROM transactions WHERE statementId = :statementId")
    suspend fun deleteTxnsFor(statementId: Long)

    @Query("SELECT * FROM transactions WHERE cardId = :cardId")
    suspend fun allTxnsForCard(cardId: Long): List<Txn>

    @Query("DELETE FROM transactions WHERE statementId IS NULL AND (reference LIKE 'SMS:%' OR reference LIKE 'NOTIF:%')")
    suspend fun deleteAllLiveAlertTxns()

    @Query("UPDATE transactions SET categoryId = :categoryId WHERE merchant LIKE '%' || :pattern || '%'")
    suspend fun recategorise(pattern: String, categoryId: Long?)

    @Query("SELECT * FROM transactions")
    suspend fun txns(): List<Txn>

    // Categories and rules
    @Query("SELECT * FROM categories ORDER BY name")
    fun observeCategories(): Flow<List<Category>>

    @Query("SELECT * FROM categories")
    suspend fun categories(): List<Category>

    @Insert
    suspend fun insertCategory(c: Category): Long

    @Query("SELECT * FROM category_rules ORDER BY priority DESC, LENGTH(pattern) DESC")
    suspend fun rules(): List<CategoryRule>

    @Insert
    suspend fun insertRule(r: CategoryRule): Long

    @Query("DELETE FROM category_rules WHERE pattern = :pattern COLLATE NOCASE")
    suspend fun deleteRulesFor(pattern: String)

    // Mail sources (multi-account)
    @Query("SELECT * FROM mail_source ORDER BY id ASC")
    fun observeMailSources(): Flow<List<MailSource>>

    @Query("SELECT * FROM mail_source ORDER BY CASE WHEN user != '' AND passwordEnc IS NOT NULL THEN 0 ELSE 1 END, id ASC LIMIT 1")
    suspend fun mailSource(): MailSource?

    @Query("SELECT * FROM mail_source ORDER BY id ASC")
    suspend fun mailSources(): List<MailSource>

    @Query("SELECT * FROM mail_source WHERE profileEnc IS NOT NULL ORDER BY id ASC LIMIT 1")
    suspend fun profileCarrier(): MailSource?

    @Upsert
    suspend fun upsertMailSource(m: MailSource)

    @Query("DELETE FROM mail_source WHERE id = :id")
    suspend fun deleteMailSourceById(id: Int)

    @Query("DELETE FROM mail_source")
    suspend fun deleteMailSource()

    // Import log
    @Query("SELECT * FROM import_log ORDER BY receivedAt DESC LIMIT 200")
    fun observeImportLog(): Flow<List<ImportLog>>

    @Query("SELECT * FROM import_log WHERE `key` = :key")
    suspend fun logEntry(key: String): ImportLog?

    @Query("SELECT * FROM import_log WHERE outcome = 'locked' ORDER BY receivedAt DESC")
    suspend fun lockedLogs(): List<ImportLog>

    @Query("SELECT * FROM import_log ORDER BY receivedAt DESC LIMIT 200")
    suspend fun importLogList(): List<ImportLog>

    @Upsert
    suspend fun upsertLog(l: ImportLog)

    /** Addresses that have actually sent us statements: searched first next time. */
    @Query("SELECT DISTINCT sender FROM import_log WHERE outcome IN ('imported', 'needs_review', 'duplicate', 'duplicate_reprocess', 'locked', 'unmatched') AND sender LIKE '%@%'")
    suspend fun statementSenders(): List<String>

    @Query("UPDATE import_log SET outcome = 'dismissed' WHERE `key` = :key")
    suspend fun dismissLog(key: String)

    @Upsert
    suspend fun upsertSenderCard(s: SenderCard)

    @Query("SELECT cardId FROM sender_cards WHERE sender = :sender")
    suspend fun cardForSender(sender: String): Long?

    // PDFs waiting for a fix
    @Upsert
    suspend fun keepPdf(p: PendingPdf)

    @Query("SELECT * FROM pending_pdfs WHERE `key` = :key")
    suspend fun pendingPdf(key: String): PendingPdf?

    @Query("DELETE FROM pending_pdfs WHERE `key` = :key")
    suspend fun dropPdf(key: String)

    @Query("SELECT `key` FROM pending_pdfs")
    fun observePendingKeys(): Flow<List<String>>

    @Query("DELETE FROM import_log WHERE outcome IN ('locked', 'unmatched', 'unparsed', 'error')")
    suspend fun clearRetryableLog()

    /** Inserts a statement and its lines together. Returns the statement id. */
    @Transaction
    suspend fun insertStatementWithLines(s: Statement, lines: List<Txn>): Long {
        val id = insertStatement(s)
        lines.forEach { insertTxn(it.copy(statementId = id)) }
        return id
    }

    @Transaction
    suspend fun replaceStatementLines(statementId: Long, lines: List<Txn>): Int {
        deleteTxnsFor(statementId)
        return lines.count { insertTxn(it) != -1L }
    }

    @Transaction
    suspend fun replaceStatementWithLines(statement: Statement, lines: List<Txn>) {
        updateStatement(statement)
        deleteTxnsFor(statement.id)
        lines.forEach { insertTxn(it.copy(statementId = statement.id)) }
    }

    // Card tags (separate from transaction categories)
    @Query("SELECT * FROM card_tags ORDER BY name")
    fun observeCardTags(): Flow<List<CardTag>>

    @Query("SELECT * FROM card_tags")
    suspend fun cardTags(): List<CardTag>

    @Insert
    suspend fun insertCardTag(tag: CardTag): Long

    @Update
    suspend fun updateCardTag(tag: CardTag)

    @Query("DELETE FROM card_tags WHERE id = :id")
    suspend fun deleteCardTag(id: Long)
}
