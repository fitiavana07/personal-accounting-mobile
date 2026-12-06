package dev.fitiavana.accounting.features.backup

import dev.fitiavana.accounting.features.alerts.AlertDao
import dev.fitiavana.accounting.features.alerts.GainLossAlert
import dev.fitiavana.accounting.features.bankaccounts.BankAccount
import dev.fitiavana.accounting.features.bankaccounts.BankAccountDao
import dev.fitiavana.accounting.features.bankaccounts.BankAccountTransaction
import dev.fitiavana.accounting.features.monitors.Monitor
import dev.fitiavana.accounting.features.monitors.MonitorDao
import dev.fitiavana.accounting.features.balances.AccountBalanceDao
import dev.fitiavana.accounting.features.accounts.AccountDao
import dev.fitiavana.accounting.features.exchangerates.ExchangeRateCacheDao
import dev.fitiavana.accounting.features.instruments.InstrumentDao
import dev.fitiavana.accounting.features.settings.AppSettingsDao
import dev.fitiavana.accounting.features.transactions.TransactionDao
import dev.fitiavana.accounting.features.accounts.Account
import dev.fitiavana.accounting.features.balances.AccountBalance
import dev.fitiavana.accounting.features.exchangerates.ExchangeRateCache
import dev.fitiavana.accounting.features.instruments.Instrument
import dev.fitiavana.accounting.features.settings.AppSettings
import dev.fitiavana.accounting.features.sync.ChangeTracker
import dev.fitiavana.accounting.features.sync.RecordKey
import dev.fitiavana.accounting.features.sync.SyncKind
import dev.fitiavana.accounting.features.templates.TemplateDao
import dev.fitiavana.accounting.features.templates.TemplateEntry
import dev.fitiavana.accounting.features.templates.TransactionTemplate
import dev.fitiavana.accounting.features.transactions.Transaction
import dev.fitiavana.accounting.features.transactions.TransactionEntry
import dev.fitiavana.accounting.db.AppDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

sealed class RestoreResult {
    object Success : RestoreResult()

    /** Restored from a backup made by an older schema; fields it lacks took their defaults. */
    data class SuccessFromOlderVersion(
        val backupVersion: Int,
        val currentVersion: Int
    ) : RestoreResult()

    /** The backup comes from a newer schema than this app knows, so it is refused. */
    data class SchemaMismatch(
        val backupVersion: Int,
        val currentVersion: Int
    ) : RestoreResult()

    data class Error(val message: String) : RestoreResult()
}

/**
 * Exports/restores the entire database as a single JSON document. Restore is a full
 * replace (wipe then insert), not a merge, since FK constraints here use RESTRICT and a
 * row-level merge could leave references pointing at data absent from the backup.
 * Row shapes live in BackupRowJson.kt, shared with the P2P sync payload.
 */
class BackupRepository(
    private val database: AppDatabase,
    private val accountDao: AccountDao,
    private val instrumentDao: InstrumentDao,
    private val transactionDao: TransactionDao,
    private val balanceDao: AccountBalanceDao,
    private val exchangeRateCacheDao: ExchangeRateCacheDao,
    private val appSettingsDao: AppSettingsDao,
    private val templateDao: TemplateDao,
    private val alertDao: AlertDao,
    private val monitorDao: MonitorDao,
    private val bankAccountDao: BankAccountDao,
    private val tracker: ChangeTracker
) {

    fun export(): String {
        val root = JSONObject()
        root.put(KEY_SCHEMA_VERSION, AppDatabase.SCHEMA_VERSION)
        root.put(KEY_EXPORTED_AT, System.currentTimeMillis())
        root.put(
            KEY_INSTRUMENTS,
            instrumentDao.getAllSync().toJsonArray { it.toJson() })
        root.put(
            KEY_ACCOUNTS,
            accountDao.getAllSync().toJsonArray { it.toJson() })
        root.put(
            KEY_TRANSACTIONS,
            transactionDao.getAllTransactionsSync()
                .toJsonArray { it.toJson() })
        root.put(
            KEY_TRANSACTION_ENTRIES,
            transactionDao.getAllEntriesSync().toJsonArray { it.toJson() })
        root.put(
            KEY_ACCOUNT_BALANCES,
            balanceDao.getAllSync().toJsonArray { it.toJson() })
        root.put(
            KEY_EXCHANGE_RATE_CACHE,
            exchangeRateCacheDao.getAllSync().toJsonArray { it.toJson() })
        root.put(
            KEY_TEMPLATES,
            templateDao.getAllTemplatesSync().toJsonArray { it.toJson() })
        root.put(
            KEY_TEMPLATE_ENTRIES,
            templateDao.getAllEntriesSync().toJsonArray { it.toJson() })
        // The alerts only: their detection state is device-local and is re-seeded silently after a restore.
        root.put(
            KEY_ALERTS,
            alertDao.getAllSync().toJsonArray { it.toJson() })
        // Same for the monitors: only their configuration.
        root.put(
            KEY_MONITORS,
            monitorDao.getAllSync().toJsonArray { it.toJson() })
        root.put(
            KEY_BANK_ACCOUNTS,
            bankAccountDao.getAllAccountsSync().toJsonArray { it.toJson() })
        root.put(
            KEY_BANK_ACCOUNT_TRANSACTIONS,
            bankAccountDao.getAllTransactionsSync().toJsonArray { it.toJson() })
        val settings = appSettingsDao.getSync()
        if (settings != null) {
            root.put(KEY_APP_SETTINGS, settings.toJson())
        }
        return root.toString(2)
    }

    fun restore(json: String): RestoreResult {
        val root: JSONObject
        try {
            root = JSONObject(json)
        } catch (e: JSONException) {
            return RestoreResult.Error("Backup file is not valid JSON: ${e.message}")
        }

        val backupVersion: Int
        try {
            backupVersion = root.getInt(KEY_SCHEMA_VERSION)
        } catch (e: JSONException) {
            return RestoreResult.Error("Backup file is missing a schema version")
        }
        if (backupVersion > AppDatabase.SCHEMA_VERSION) {
            return RestoreResult.SchemaMismatch(
                backupVersion,
                AppDatabase.SCHEMA_VERSION
            )
        }

        val instruments: List<Instrument>
        val accounts: List<Account>
        val transactions: List<Transaction>
        val entries: List<TransactionEntry>
        val balances: List<AccountBalance>
        val rates: List<ExchangeRateCache>
        val settings: AppSettings?
        val templates: List<TransactionTemplate>
        val templateEntries: List<TemplateEntry>
        val alerts: List<GainLossAlert>
        val monitors: List<Monitor>
        val bankAccounts: List<BankAccount>
        val bankTransactions: List<BankAccountTransaction>
        try {
            instruments = root.getJSONArray(KEY_INSTRUMENTS)
                .toList { instrumentFromJson(it) }
            accounts =
                root.getJSONArray(KEY_ACCOUNTS).toList { accountFromJson(it) }
            transactions = root.getJSONArray(KEY_TRANSACTIONS)
                .toList { transactionFromJson(it) }
            entries = root.getJSONArray(KEY_TRANSACTION_ENTRIES)
                .toList { transactionEntryFromJson(it) }
            balances = root.getJSONArray(KEY_ACCOUNT_BALANCES)
                .toList { accountBalanceFromJson(it) }
            rates = root.getJSONArray(KEY_EXCHANGE_RATE_CACHE)
                .toList { exchangeRateCacheFromJson(it) }
            // Optional so a hand-edited backup without templates still restores.
            templates = (root.optJSONArray(KEY_TEMPLATES) ?: JSONArray())
                .toList { templateFromJson(it) }
            templateEntries = (root.optJSONArray(KEY_TEMPLATE_ENTRIES) ?: JSONArray())
                .toList { templateEntryFromJson(it) }
            // Optional: backups made before alerts existed have none.
            alerts = (root.optJSONArray(KEY_ALERTS) ?: JSONArray())
                .toList { alertFromJson(it) }
            // Optional: backups made before monitors existed have none.
            // Backups made before the rename (schema 28) store them under the old key.
            monitors = (root.optJSONArray(KEY_MONITORS) ?: root.optJSONArray(LEGACY_KEY_CHAIN_MONITORS) ?: JSONArray())
                .toList { monitorFromJson(it) }
            // Optional: backups made before bank accounts existed have none.
            bankAccounts = (root.optJSONArray(KEY_BANK_ACCOUNTS) ?: JSONArray())
                .toList { bankAccountFromJson(it) }
            bankTransactions = (root.optJSONArray(KEY_BANK_ACCOUNT_TRANSACTIONS) ?: JSONArray())
                .toList { bankAccountTransactionFromJson(it) }
            settings =if (root.has(KEY_APP_SETTINGS)) {
                appSettingsFromJson(root.getJSONObject(KEY_APP_SETTINGS))
            } else {
                null
            }
        } catch (e: JSONException) {
            return RestoreResult.Error("Backup file is malformed: ${e.message}")
        }

        database.runInTransaction {
            // Delete children before parents to respect RESTRICT foreign keys.
            alertDao.deleteAll()
            monitorDao.deleteAll()
            bankAccountDao.deleteAllAccounts() // the foreign key cascade removes their transactions
            templateDao.deleteAllEntries()
            templateDao.deleteAllTemplates()
            transactionDao.deleteAllEntries()
            transactionDao.deleteAll()
            balanceDao.deleteAll()
            accountDao.deleteAll()
            exchangeRateCacheDao.deleteAll()
            instrumentDao.deleteAll()

            // Insert parents before children.
            instrumentDao.insertAll(instruments)
            accountDao.insertAll(accounts)
            transactionDao.insertAllTransactions(transactions)
            transactionDao.insertAllEntries(entries)
            balanceDao.insertAll(balances)
            exchangeRateCacheDao.insertAll(rates)
            templateDao.insertTemplates(templates)
            templateDao.insertEntries(templateEntries)
            alertDao.insertAll(alerts)
            monitorDao.insertAll(monitors)
            bankAccountDao.insertAccounts(bankAccounts)
            bankAccountDao.insertTransactions(bankTransactions)
            if (settings != null) {
                appSettingsDao.upsert(settings)
            }

            // A restore is a bulk local write: restamp what it brought and tombstone what it replaced,
            // otherwise the next sync would bring the old data back.
            tracker.replaceAll(
                (instruments.map { RecordKey(SyncKind.INSTRUMENT, it.code) } +
                        accounts.map { RecordKey(SyncKind.ACCOUNT, it.id) } +
                        transactions.map { RecordKey(SyncKind.TRANSACTION, it.id) } +
                        templates.map { RecordKey(SyncKind.TEMPLATE, it.id) } +
                        alerts.map { RecordKey(SyncKind.ALERT, it.id) } +
                        monitors.map { RecordKey(SyncKind.MONITOR, it.id) } +
                        bankAccounts.map { RecordKey(SyncKind.BANK_ACCOUNT, it.id) } +
                        bankTransactions.map { RecordKey(SyncKind.BANK_ACCOUNT_TRANSACTION, it.id) } +
                        listOfNotNull(
                            appSettingsDao.getSync()
                                ?.let { RecordKey(SyncKind.SETTINGS, AppSettings.SINGLETON_ID.toString()) }
                        )).toSet()
            )
        }

        return if (backupVersion < AppDatabase.SCHEMA_VERSION) {
            RestoreResult.SuccessFromOlderVersion(backupVersion, AppDatabase.SCHEMA_VERSION)
        } else {
            RestoreResult.Success
        }
    }

    companion object {
        private const val KEY_SCHEMA_VERSION = "schemaVersion"
        private const val KEY_EXPORTED_AT = "exportedAt"
        private const val KEY_INSTRUMENTS = "instruments"
        private const val KEY_ACCOUNTS = "accounts"
        private const val KEY_TRANSACTIONS = "transactions"
        private const val KEY_TRANSACTION_ENTRIES = "transactionEntries"
        private const val KEY_ACCOUNT_BALANCES = "accountBalances"
        private const val KEY_EXCHANGE_RATE_CACHE = "exchangeRateCache"
        private const val KEY_APP_SETTINGS = "appSettings"
        private const val KEY_TEMPLATES = "transactionTemplates"
        private const val KEY_TEMPLATE_ENTRIES = "templateEntries"
        private const val KEY_ALERTS = "gainLossAlerts"
        private const val KEY_MONITORS = "monitors"
        private const val LEGACY_KEY_CHAIN_MONITORS = "chainMonitors"
        private const val KEY_BANK_ACCOUNTS = "bankAccounts"
        private const val KEY_BANK_ACCOUNT_TRANSACTIONS = "bankAccountTransactions"
    }
}
