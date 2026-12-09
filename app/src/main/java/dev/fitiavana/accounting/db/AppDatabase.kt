package dev.fitiavana.accounting.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.fitiavana.accounting.features.accounts.Account
import dev.fitiavana.accounting.features.accounts.AccountDao
import dev.fitiavana.accounting.features.alerts.AlertDao
import dev.fitiavana.accounting.features.alerts.AlertState
import dev.fitiavana.accounting.features.alerts.GainLossAlert
import dev.fitiavana.accounting.features.bankaccounts.BankAccount
import dev.fitiavana.accounting.features.bankaccounts.BankAccountDao
import dev.fitiavana.accounting.features.bankaccounts.BankAccountTransaction
import dev.fitiavana.accounting.features.monitors.Monitor
import dev.fitiavana.accounting.features.monitors.MonitorDao
import dev.fitiavana.accounting.features.monitors.MonitorState
import dev.fitiavana.accounting.features.balances.AccountBalance
import dev.fitiavana.accounting.features.balances.AccountBalanceDao
import dev.fitiavana.accounting.features.exchangerates.ExchangeRateCache
import dev.fitiavana.accounting.features.exchangerates.ExchangeRateCacheDao
import dev.fitiavana.accounting.features.instruments.Instrument
import dev.fitiavana.accounting.features.instruments.InstrumentDao
import dev.fitiavana.accounting.features.settings.AppSettings
import dev.fitiavana.accounting.features.settings.AppSettingsDao
import dev.fitiavana.accounting.features.sync.SyncDao
import dev.fitiavana.accounting.features.sync.SyncMetaDao
import dev.fitiavana.accounting.features.sync.ServerSyncMetaDao
import dev.fitiavana.accounting.features.sync.ServerSyncMetaRow
import dev.fitiavana.accounting.features.sync.SyncMetaRow
import dev.fitiavana.accounting.features.templates.TemplateDao
import dev.fitiavana.accounting.features.templates.TemplateEntry
import dev.fitiavana.accounting.features.templates.TransactionTemplate
import dev.fitiavana.accounting.features.transactions.Transaction
import dev.fitiavana.accounting.features.transactions.TransactionDao
import dev.fitiavana.accounting.features.transactions.TransactionEntry

@Database(
    entities = [Account::class, Transaction::class, TransactionEntry::class,
        AccountBalance::class, Instrument::class, ExchangeRateCache::class, AppSettings::class,
        TransactionTemplate::class, TemplateEntry::class, SyncMetaRow::class, ServerSyncMetaRow::class,
        GainLossAlert::class, AlertState::class, Monitor::class, MonitorState::class,
        BankAccount::class, BankAccountTransaction::class],
    version = AppDatabase.SCHEMA_VERSION
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun transactionDao(): TransactionDao
    abstract fun accountBalanceDao(): AccountBalanceDao
    abstract fun instrumentDao(): InstrumentDao
    abstract fun exchangeRateCacheDao(): ExchangeRateCacheDao
    abstract fun appSettingsDao(): AppSettingsDao
    abstract fun templateDao(): TemplateDao
    abstract fun syncMetaDao(): SyncMetaDao
    abstract fun serverSyncMetaDao(): ServerSyncMetaDao
    abstract fun syncDao(): SyncDao
    abstract fun alertDao(): AlertDao
    abstract fun monitorDao(): MonitorDao
    abstract fun bankAccountDao(): BankAccountDao

    companion object {
        const val SCHEMA_VERSION = 29

        @Volatile
        private var instance: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `transactions` (" +
                            "`id` TEXT NOT NULL PRIMARY KEY, " +
                            "`creationTimestamp` INTEGER NOT NULL, " +
                            "`transactionDatetime` INTEGER NOT NULL, " +
                            "`note` TEXT NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `transaction_entries` (" +
                            "`id` TEXT NOT NULL PRIMARY KEY, " +
                            "`transactionId` TEXT NOT NULL, " +
                            "`accountId` TEXT NOT NULL, " +
                            "`debitAmount` REAL, " +
                            "`creditAmount` REAL, " +
                            "FOREIGN KEY(`transactionId`) REFERENCES `transactions`(`id`) ON DELETE CASCADE, " +
                            "FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) ON DELETE RESTRICT)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_entries_transactionId` ON `transaction_entries` (`transactionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_entries_accountId` ON `transaction_entries` (`accountId`)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `transaction_entries_new` (" +
                            "`id` TEXT NOT NULL PRIMARY KEY, " +
                            "`transactionId` TEXT NOT NULL, " +
                            "`accountId` TEXT NOT NULL, " +
                            "`debitAmount` INTEGER, " +
                            "`creditAmount` INTEGER, " +
                            "FOREIGN KEY(`transactionId`) REFERENCES `transactions`(`id`) ON DELETE CASCADE, " +
                            "FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) ON DELETE RESTRICT)"
                )
                db.execSQL(
                    "INSERT INTO `transaction_entries_new` SELECT `id`, `transactionId`, `accountId`, " +
                            "CAST(`debitAmount` AS INTEGER), CAST(`creditAmount` AS INTEGER) FROM `transaction_entries`"
                )
                db.execSQL("DROP TABLE `transaction_entries`")
                db.execSQL("ALTER TABLE `transaction_entries_new` RENAME TO `transaction_entries`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_entries_transactionId` ON `transaction_entries` (`transactionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_entries_accountId` ON `transaction_entries` (`accountId`)")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `accounts` ADD COLUMN `type` TEXT NOT NULL DEFAULT 'asset'")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `account_balances` (" +
                            "`accountId` TEXT NOT NULL PRIMARY KEY, " +
                            "`balance` INTEGER NOT NULL, " +
                            "`updatedAt` INTEGER NOT NULL, " +
                            "`createdAt` INTEGER NOT NULL, " +
                            "FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) ON DELETE CASCADE)"
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `instruments` (" +
                            "`code` TEXT NOT NULL PRIMARY KEY, " +
                            "`note` TEXT NOT NULL, " +
                            "`type` TEXT NOT NULL)"
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `accounts` ADD COLUMN `instrument_code` TEXT REFERENCES `instruments`(`code`) ON DELETE SET NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_accounts_instrument_code` ON `accounts` (`instrument_code`)")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `instruments` ADD COLUMN `decimalPlaces` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `transaction_entries` ADD COLUMN `instrumentAmount` INTEGER")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `transaction_entries_new` (" +
                            "`id` TEXT NOT NULL PRIMARY KEY, " +
                            "`transactionId` TEXT NOT NULL, " +
                            "`accountId` TEXT NOT NULL, " +
                            "`debitAmount` INTEGER, " +
                            "`creditAmount` INTEGER, " +
                            "`instrumentDebitAmount` INTEGER, " +
                            "`instrumentCreditAmount` INTEGER, " +
                            "FOREIGN KEY(`transactionId`) REFERENCES `transactions`(`id`) ON DELETE CASCADE, " +
                            "FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) ON DELETE RESTRICT)"
                )
                db.execSQL(
                    "INSERT INTO `transaction_entries_new` SELECT `id`, `transactionId`, `accountId`, " +
                            "`debitAmount`, `creditAmount`, NULL, NULL FROM `transaction_entries`"
                )
                db.execSQL("DROP TABLE `transaction_entries`")
                db.execSQL("ALTER TABLE `transaction_entries_new` RENAME TO `transaction_entries`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_entries_transactionId` ON `transaction_entries` (`transactionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_entries_accountId` ON `transaction_entries` (`accountId`)")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `account_balances` ADD COLUMN `instrumentBalance` INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Rename instrument_code -> instrumentCode (SQLite <3.25 has no RENAME COLUMN)
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `accounts_new` (" +
                            "`id` TEXT NOT NULL PRIMARY KEY, " +
                            "`name` TEXT NOT NULL, " +
                            "`type` TEXT NOT NULL, " +
                            "`instrumentCode` TEXT REFERENCES `instruments`(`code`) ON DELETE SET NULL)"
                )
                db.execSQL(
                    "INSERT INTO `accounts_new` SELECT `id`, `name`, `type`, `instrument_code` FROM `accounts`"
                )
                db.execSQL("DROP TABLE `accounts`")
                db.execSQL("ALTER TABLE `accounts_new` RENAME TO `accounts`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_accounts_instrumentCode` ON `accounts` (`instrumentCode`)")
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `accounts` ADD COLUMN `intermediaryInstrumentCode` TEXT REFERENCES `instruments`(`code`) ON DELETE SET NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_accounts_intermediaryInstrumentCode` ON `accounts` (`intermediaryInstrumentCode`)")
                db.execSQL("ALTER TABLE `transaction_entries` ADD COLUMN `intermediaryDebitAmount` INTEGER")
                db.execSQL("ALTER TABLE `transaction_entries` ADD COLUMN `intermediaryCreditAmount` INTEGER")
                db.execSQL("ALTER TABLE `account_balances` ADD COLUMN `intermediaryBalance` INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // SQLite <3.25 has no RENAME COLUMN — recreate table
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `transactions_new` (" +
                            "`id` TEXT NOT NULL PRIMARY KEY, " +
                            "`createdAt` INTEGER NOT NULL, " +
                            "`transactionDatetime` INTEGER NOT NULL, " +
                            "`note` TEXT NOT NULL)"
                )
                db.execSQL(
                    "INSERT INTO `transactions_new` SELECT `id`, `creationTimestamp`, `transactionDatetime`, `note` FROM `transactions`"
                )
                db.execSQL("DROP TABLE `transactions`")
                db.execSQL("ALTER TABLE `transactions_new` RENAME TO `transactions`")
            }
        }

        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Fix accounts FK constraints: SET NULL → RESTRICT, and add missing indices
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `accounts_new` (" +
                            "`id` TEXT NOT NULL PRIMARY KEY, " +
                            "`name` TEXT NOT NULL, " +
                            "`type` TEXT NOT NULL, " +
                            "`instrumentCode` TEXT, " +
                            "`intermediaryInstrumentCode` TEXT, " +
                            "FOREIGN KEY(`instrumentCode`) REFERENCES `instruments`(`code`) ON DELETE RESTRICT, " +
                            "FOREIGN KEY(`intermediaryInstrumentCode`) REFERENCES `instruments`(`code`) ON DELETE RESTRICT)"
                )
                db.execSQL(
                    "INSERT INTO `accounts_new` SELECT `id`, `name`, `type`, `instrumentCode`, `intermediaryInstrumentCode` FROM `accounts`"
                )
                db.execSQL("DROP TABLE `accounts`")
                db.execSQL("ALTER TABLE `accounts_new` RENAME TO `accounts`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_accounts_instrumentCode` ON `accounts` (`instrumentCode`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_accounts_intermediaryInstrumentCode` ON `accounts` (`intermediaryInstrumentCode`)")
            }
        }

        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `instruments` ADD COLUMN `coingeckoId` TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `exchange_rate_cache` (" +
                            "`pairKey` TEXT NOT NULL PRIMARY KEY, " +
                            "`instrumentCode` TEXT NOT NULL, " +
                            "`intermediaryCode` TEXT NOT NULL, " +
                            "`rate` REAL NOT NULL, " +
                            "`fetchedAt` INTEGER NOT NULL)"
                )
            }
        }

        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `instruments` ADD COLUMN `stockApiSymbol` TEXT")
            }
        }

        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `app_settings` (" +
                            "`id` INTEGER NOT NULL PRIMARY KEY, " +
                            "`monthlyLivingExpenses` INTEGER NOT NULL)"
                )
            }
        }

        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `accounts` ADD COLUMN `liquidityLevel` TEXT")
            }
        }

        /**
         * Adds transaction templates. Version 18 shipped with exactly this, so never change it: a database
         * already on 18 would no longer match what Room expects. Internal so its SQL can be checked against
         * Room's generated schema.
         */
        internal val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `transaction_templates` (" +
                            "`id` TEXT NOT NULL, " +
                            "`name` TEXT NOT NULL, " +
                            "`mode` TEXT NOT NULL, " +
                            "`createdAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `template_entries` (" +
                            "`id` TEXT NOT NULL, " +
                            "`templateId` TEXT NOT NULL, " +
                            "`accountId` TEXT NOT NULL, " +
                            "`slot` TEXT NOT NULL, " +
                            "`position` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`), " +
                            "FOREIGN KEY(`templateId`) REFERENCES `transaction_templates`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE, " +
                            "FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_template_entries_templateId` ON `template_entries` (`templateId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_template_entries_accountId` ON `template_entries` (`accountId`)")
            }
        }

        /** Adds the accounts' APR (Earn). Internal so it can be checked against Room's generated schema. */
        internal val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Skip if a development build already added the column, so the upgrade can't fail with "duplicate column".
                val hasColumn = db.query("PRAGMA table_info(`accounts`)").use { cursor ->
                    var found = false
                    while (cursor.moveToNext()) {
                        if (cursor.getString(1) == "aprPercent") found = true
                    }
                    found
                }
                if (!hasColumn) db.execSQL("ALTER TABLE `accounts` ADD COLUMN `aprPercent` REAL")
            }
        }

        /**
         * Adds the sync stamps (P2P sync). Existing rows get no stamp: a row without one reads as older
         * than any real write. Internal so it can be checked against Room's generated schema.
         */
        internal val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_meta` (" +
                            "`kind` TEXT NOT NULL, " +
                            "`id` TEXT NOT NULL, " +
                            "`stampTime` INTEGER NOT NULL, " +
                            "`stampDevice` TEXT NOT NULL, " +
                            "`deleted` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`kind`, `id`))"
                )
            }
        }

        /** Adds the accounts' income-on-intermediary flag. Internal so it can be checked against Room's generated schema. */
        internal val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val hasColumn = db.query("PRAGMA table_info(`accounts`)").use { cursor ->
                    var found = false
                    while (cursor.moveToNext()) {
                        if (cursor.getString(1) == "incomeOnIntermediary") found = true
                    }
                    found
                }
                if (!hasColumn) {
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `incomeOnIntermediary` INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        /** Adds the accounts' pre-associated revenue account. Internal so it can be checked against Room's generated schema. */
        internal val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val hasColumn = db.query("PRAGMA table_info(`accounts`)").use { cursor ->
                    var found = false
                    while (cursor.moveToNext()) {
                        if (cursor.getString(1) == "linkedRevenueAccountId") found = true
                    }
                    found
                }
                if (!hasColumn) {
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `linkedRevenueAccountId` TEXT")
                }
            }
        }

        /**
         * Adds the gain/loss alerts and their device-local state. Internal so its SQL can be checked
         * against Room's generated schema.
         */
        internal val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `gain_loss_alerts` (" +
                            "`id` TEXT NOT NULL, " +
                            "`accountId` TEXT NOT NULL, " +
                            "`type` TEXT NOT NULL, " +
                            "`thresholdPercent` REAL NOT NULL, " +
                            "`createdAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`), " +
                            "FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_gain_loss_alerts_accountId` ON `gain_loss_alerts` (`accountId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `alert_states` (" +
                            "`alertId` TEXT NOT NULL, " +
                            "`armed` INTEGER NOT NULL, " +
                            "`signature` TEXT NOT NULL, " +
                            "PRIMARY KEY(`alertId`), " +
                            "FOREIGN KEY(`alertId`) REFERENCES `gain_loss_alerts`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
            }
        }

        /** Adds the settings' pinned account (the asset shown first on Home). Internal so it can be checked against Room's generated schema. */
        internal val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val hasColumn = db.query("PRAGMA table_info(`app_settings`)").use { cursor ->
                    var found = false
                    while (cursor.moveToNext()) {
                        if (cursor.getString(1) == "pinnedAccountId") found = true
                    }
                    found
                }
                if (!hasColumn) {
                    db.execSQL("ALTER TABLE `app_settings` ADD COLUMN `pinnedAccountId` TEXT")
                }
            }
        }

        /**
         * Adds the chain monitors and their device-local state. Internal so its SQL can be checked
         * against Room's generated schema.
         */
        internal val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `chain_monitors` (" +
                            "`id` TEXT NOT NULL, " +
                            "`label` TEXT NOT NULL, " +
                            "`holderAddress` TEXT NOT NULL, " +
                            "`tokenAddress` TEXT NOT NULL, " +
                            "`tokenSymbol` TEXT NOT NULL, " +
                            "`tokenDecimals` INTEGER NOT NULL, " +
                            "`threshold` TEXT NOT NULL, " +
                            "`intervalMinutes` INTEGER NOT NULL, " +
                            "`createdAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `chain_monitor_states` (" +
                            "`monitorId` TEXT NOT NULL, " +
                            "`armed` INTEGER NOT NULL, " +
                            "`signature` TEXT NOT NULL, " +
                            "`lastCheckedAt` INTEGER NOT NULL, " +
                            "`lastBalance` TEXT, " +
                            "PRIMARY KEY(`monitorId`), " +
                            "FOREIGN KEY(`monitorId`) REFERENCES `chain_monitors`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
            }
        }

        /**
         * Adds the bank accounts and their transactions. Internal so its SQL can be checked
         * against Room's generated schema.
         */
        internal val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bank_accounts` (" +
                            "`id` TEXT NOT NULL, " +
                            "`name` TEXT NOT NULL, " +
                            "`balance` INTEGER NOT NULL, " +
                            "`balanceDate` INTEGER, " +
                            "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bank_account_transactions` (" +
                            "`id` TEXT NOT NULL, " +
                            "`accountId` TEXT NOT NULL, " +
                            "`amount` INTEGER NOT NULL, " +
                            "`note` TEXT NOT NULL, " +
                            "`createdAt` INTEGER NOT NULL, " +
                            "`transactionDateTime` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`), " +
                            "FOREIGN KEY(`accountId`) REFERENCES `bank_accounts`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_bank_account_transactions_accountId` " +
                            "ON `bank_account_transactions` (`accountId`)"
                )
            }
        }

        /** Adds the transactions' nullable exchange rate (sell-to-base swap). Internal so it can be checked against Room's generated schema. */
        internal val MIGRATION_26_27 = object : Migration(26, 27) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val hasColumn = db.query("PRAGMA table_info(`transactions`)").use { cursor ->
                    var found = false
                    while (cursor.moveToNext()) {
                        if (cursor.getString(1) == "exchange_rate") found = true
                    }
                    found
                }
                if (!hasColumn) {
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `exchange_rate` REAL")
                }
            }
        }

        /**
         * Renames the chain monitor tables to `monitors` / `monitor_states` and their sync kind to
         * MONITOR, and gives monitors a `type` (existing ones become DEFI) and a nullable P2P `side`. The tables are rebuilt rather than renamed so the foreign key of the states
         * points at the new table on every SQLite version. Internal so it can be checked against
         * Room's generated schema.
         */
        internal val MIGRATION_27_28 = object : Migration(27, 28) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `monitors` (" +
                            "`id` TEXT NOT NULL, " +
                            "`label` TEXT NOT NULL, " +
                            "`holderAddress` TEXT NOT NULL, " +
                            "`tokenAddress` TEXT NOT NULL, " +
                            "`tokenSymbol` TEXT NOT NULL, " +
                            "`tokenDecimals` INTEGER NOT NULL, " +
                            "`threshold` TEXT NOT NULL, " +
                            "`intervalMinutes` INTEGER NOT NULL, " +
                            "`createdAt` INTEGER NOT NULL, " +
                            "`type` TEXT NOT NULL DEFAULT 'DEFI', " +
                            "`side` TEXT, " +
                            "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `monitor_states` (" +
                            "`monitorId` TEXT NOT NULL, " +
                            "`armed` INTEGER NOT NULL, " +
                            "`signature` TEXT NOT NULL, " +
                            "`lastCheckedAt` INTEGER NOT NULL, " +
                            "`lastBalance` TEXT, " +
                            "PRIMARY KEY(`monitorId`), " +
                            "FOREIGN KEY(`monitorId`) REFERENCES `monitors`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO `monitors` (`id`, `label`, `holderAddress`, `tokenAddress`, " +
                            "`tokenSymbol`, `tokenDecimals`, `threshold`, `intervalMinutes`, `createdAt`) " +
                            "SELECT `id`, `label`, `holderAddress`, `tokenAddress`, `tokenSymbol`, " +
                            "`tokenDecimals`, `threshold`, `intervalMinutes`, `createdAt` FROM `chain_monitors`"
                )
                db.execSQL("INSERT OR IGNORE INTO `monitor_states` SELECT * FROM `chain_monitor_states`")
                db.execSQL("DROP TABLE `chain_monitor_states`")
                db.execSQL("DROP TABLE `chain_monitors`")
                db.execSQL("UPDATE `sync_meta` SET `kind` = 'MONITOR' WHERE `kind` = 'CHAIN_MONITOR'")
            }
        }

        /**
         * Adds `server_sync_meta`, the stamp business-app last acknowledged for each record. Existing
         * records have none, so the first synchronisation sends everything. Internal so it can be
         * checked against Room's generated schema.
         */
        internal val MIGRATION_28_29 = object : Migration(28, 29) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `server_sync_meta` (" +
                            "`kind` TEXT NOT NULL, " +
                            "`id` TEXT NOT NULL, " +
                            "`stampTime` INTEGER NOT NULL, " +
                            "`stampDevice` TEXT NOT NULL, " +
                            "PRIMARY KEY(`kind`, `id`))"
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "app.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13,
                        MIGRATION_13_14,
                        MIGRATION_14_15,
                        MIGRATION_15_16,
                        MIGRATION_16_17,
                        MIGRATION_17_18,
                        MIGRATION_18_19,
                        MIGRATION_19_20,
                        MIGRATION_20_21,
                        MIGRATION_21_22,
                        MIGRATION_22_23,
                        MIGRATION_23_24,
                        MIGRATION_24_25,
                        MIGRATION_25_26,
                        MIGRATION_26_27,
                        MIGRATION_27_28,
                        MIGRATION_28_29
                    )
                    .build().also { instance = it }
            }
        }
    }
}
