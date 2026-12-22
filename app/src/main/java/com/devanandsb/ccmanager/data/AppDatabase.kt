package com.devanandsb.ccmanager.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        Card::class, CardSecret::class, Payment::class,
        Statement::class, Txn::class, Category::class, CategoryRule::class, CardTag::class, MailSource::class, ImportLog::class, PendingPdf::class, SenderCard::class,
        HolderName::class,
        BinEntry::class,
    ],
    version = 22,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): CardDao
    abstract fun ledger(): LedgerDao
    abstract fun backup(): BackupDao
    abstract fun bins(): BinDao

    companion object {
        /** Database file name (kept from the app's old name, so existing data is found). */
        const val FILE = "duely.db"

        /** Opens the SQLCipher database. [passphrase] comes from [com.devanandsb.ccmanager.security.DbKey]. */
        fun open(context: Context, passphrase: ByteArray): AppDatabase {
            System.loadLibrary("sqlcipher")
            return Room.databaseBuilder(context, AppDatabase::class.java, FILE)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        // Zero-fill freed database pages in memory and on disk, and keep temp tables in RAM.
                        try { db.execSQL("PRAGMA cipher_memory_security = ON") } catch (_: Exception) {}
                        try { db.execSQL("PRAGMA secure_delete = ON") } catch (_: Exception) {}
                        try { db.execSQL("PRAGMA temp_store = MEMORY") } catch (_: Exception) {}
                    }
                })
                .addMigrations(Repair(4), Repair(5), V6to7, V7to8, V8to9, V9to10, V10to11, V11to12, V12to13, V13to14, V14to15, V15to16, V16to17, V17to18, V18to19, V19to20, V20to21, V21to22)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                .build()
        }
    }

    private object V21to22 : Migration(21, 22) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `cards` ADD COLUMN `reminderHour` INTEGER NOT NULL DEFAULT 9")
            db.execSQL("ALTER TABLE `cards` ADD COLUMN `reminderMinute` INTEGER NOT NULL DEFAULT 0")
        }
    }

    private object V20to21 : Migration(20, 21) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `categories_clean` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `color` INTEGER NOT NULL)")
            db.execSQL("INSERT INTO `categories_clean` (`id`, `name`, `color`) SELECT `id`, `name`, `color` FROM `categories`")
            db.execSQL("DROP TABLE `categories`")
            db.execSQL("ALTER TABLE `categories_clean` RENAME TO `categories`")
        }
    }

    private object V19to20 : Migration(19, 20) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `cards` ADD COLUMN `sortOrder` INTEGER NOT NULL DEFAULT 0")
        }
    }

    private object V17to18 : Migration(17, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `card_tags` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `color` INTEGER NOT NULL, `icon` TEXT NOT NULL DEFAULT 'tag')")
            db.execSQL("INSERT INTO `card_tags` (`id`, `name`, `color`, `icon`) SELECT 1, 'Only for Bank Offers', 4280640491, 'account_balance' WHERE NOT EXISTS (SELECT 1 FROM `card_tags` WHERE `id` = 1)")
            db.execSQL("INSERT INTO `card_tags` (`id`, `name`, `color`, `icon`) SELECT 2, 'UPI Cards', 4279080072, 'qr_scanner' WHERE NOT EXISTS (SELECT 1 FROM `card_tags` WHERE `id` = 2)")
        }
    }

    private object V18to19 : Migration(18, 19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `card_tags_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `color` INTEGER NOT NULL, `icon` TEXT NOT NULL DEFAULT 'tag')")
            db.execSQL("INSERT INTO `card_tags_new` (`id`, `name`, `color`, `icon`) SELECT `id`, `name`, `color`, COALESCE(NULLIF(`icon`, ''), 'tag') FROM `card_tags`")
            db.execSQL("DROP TABLE `card_tags`")
            db.execSQL("ALTER TABLE `card_tags_new` RENAME TO `card_tags`")
            db.execSQL("UPDATE `card_tags` SET `name` = 'Only for Bank Offers', `icon` = 'account_balance' WHERE LOWER(`name`) = 'business'")
            db.execSQL("UPDATE `card_tags` SET `name` = 'UPI Cards', `icon` = 'qr_scanner' WHERE LOWER(`name`) = 'personal'")
        }
    }

    private object V16to17 : Migration(16, 17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `cards` ADD COLUMN `tagIds` TEXT NOT NULL DEFAULT ''")
        }
    }

    private object V15to16 : Migration(15, 16) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `cards` ADD COLUMN `tagId` INTEGER DEFAULT NULL")
        }
    }

    private object V14to15 : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // no-op (categories table schema expects id, name, color)
        }
    }

    private object V13to14 : Migration(13, 14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `cards` ADD COLUMN `sortOrder` INTEGER NOT NULL DEFAULT 0")
        }
    }

    /** Card types: debit and prepaid cards sit in the stack without statements or dues. */
    private object V6to7 : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `cards` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'credit'")
        }
    }

    /** Card designs: which art a card shows (null = auto). */
    private object V7to8 : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `cards` ADD COLUMN `art` TEXT")
        }
    }

    /** Optional billing: existing cards keep their cycle (1); new ones saved without a due date get 0. */
    private object V8to9 : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `cards` ADD COLUMN `billingSet` INTEGER NOT NULL DEFAULT 1")
        }
    }

    /** Saved cardholder names for suggestions. Starts empty: names stay in the vault until a card is saved again. */
    private object V9to10 : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `holder_names` (`name` TEXT NOT NULL, `lastUsed` INTEGER NOT NULL, `uses` INTEGER NOT NULL, PRIMARY KEY(`name`))",
            )
        }
    }

    /**
     * BIN table: moves the BIN lookup from an in-memory map (loaded from assets/bins_in.csv)
     * into the encrypted SQLCipher database, so the data is fully under your control.
     * The table starts empty; [com.devanandsb.ccmanager.domain.BinLookup.seed] populates it once on first run.
     */
    private object V10to11 : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `bin_entries` (`bin` INTEGER NOT NULL, `issuer` TEXT NOT NULL, `kind` TEXT NOT NULL, PRIMARY KEY(`bin`))",
            )
        }
    }

    /** Stores original alert/line source text on transactions. */
    private object V11to12 : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `sourceText` TEXT NOT NULL DEFAULT ''")
        }
    }

    /** Upgrades `mail_source` primary key to auto-generate so multiple Gmail/IMAP accounts can be connected. */
    private object V12to13 : Migration(12, 13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `mail_source_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `host` TEXT NOT NULL, `port` INTEGER NOT NULL, `user` TEXT NOT NULL, `passwordEnc` BLOB, `extraSenders` TEXT NOT NULL, `profileEnc` BLOB, `lookbackDays` INTEGER NOT NULL, `lastSyncAt` INTEGER NOT NULL, `lastResult` TEXT NOT NULL)",
            )
            db.execSQL(
                "INSERT INTO `mail_source_new` (`id`, `host`, `port`, `user`, `passwordEnc`, `extraSenders`, `profileEnc`, `lookbackDays`, `lastSyncAt`, `lastResult`) " +
                    "SELECT `id`, `host`, `port`, `user`, `passwordEnc`, `extraSenders`, `profileEnc`, `lookbackDays`, `lastSyncAt`, `lastResult` FROM `mail_source`",
            )
            db.execSQL("DROP TABLE `mail_source`")
            db.execSQL("ALTER TABLE `mail_source_new` RENAME TO `mail_source`")
        }
    }

    /**
     * Versions 4 and 5 each shipped in more than one shape during development (columns and tables were
     * added without a version bump). This brings any of them to version 6 by adding only what's missing,
     * so no data is lost whichever build was installed.
     */
    private class Repair(from: Int) : Migration(from, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            fun columns(table: String): Set<String> = db.query("PRAGMA table_info(`$table`)").use { c ->
                val i = c.getColumnIndex("name")
                buildSet { while (c.moveToNext()) add(c.getString(i)) }
            }
            fun addColumn(table: String, column: String, def: String) {
                if (column !in columns(table)) db.execSQL("ALTER TABLE `$table` ADD COLUMN `$column` $def")
            }

            addColumn("cards", "archivedAt", "INTEGER")

            addColumn("statements", "rewardPointsBalance", "INTEGER")
            addColumn("statements", "rewardPointsEarned", "INTEGER")
            addColumn("statements", "cashbackPaise", "INTEGER")
            addColumn("statements", "rewardUnit", "TEXT")
            addColumn("statements", "creditLimitPaise", "INTEGER")

            addColumn("transactions", "kind", "TEXT NOT NULL DEFAULT 'spend'")
            addColumn("transactions", "note", "TEXT NOT NULL DEFAULT ''")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `pending_pdfs` (`key` TEXT NOT NULL, `fileName` TEXT NOT NULL, `bytes` BLOB NOT NULL, PRIMARY KEY(`key`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `sender_cards` (`sender` TEXT NOT NULL, `cardId` INTEGER NOT NULL, PRIMARY KEY(`sender`), " +
                    "FOREIGN KEY(`cardId`) REFERENCES `cards`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_sender_cards_cardId` ON `sender_cards` (`cardId`)")
        }
    }
}
