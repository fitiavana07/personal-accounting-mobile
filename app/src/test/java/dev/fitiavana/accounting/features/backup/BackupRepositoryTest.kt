package dev.fitiavana.accounting.features.backup

import dev.fitiavana.accounting.features.alerts.AlertDao
import dev.fitiavana.accounting.features.alerts.AlertTypes
import dev.fitiavana.accounting.features.alerts.GainLossAlert
import dev.fitiavana.accounting.features.balances.AccountBalanceDao
import dev.fitiavana.accounting.features.bankaccounts.BankAccount
import dev.fitiavana.accounting.features.bankaccounts.BankAccountDao
import dev.fitiavana.accounting.features.bankaccounts.BankAccountTransaction
import dev.fitiavana.accounting.features.monitors.Monitor
import dev.fitiavana.accounting.features.monitors.MonitorDao
import dev.fitiavana.accounting.features.accounts.AccountDao
import dev.fitiavana.accounting.features.exchangerates.ExchangeRateCacheDao
import dev.fitiavana.accounting.features.instruments.InstrumentDao
import dev.fitiavana.accounting.features.sync.inlineTracker
import dev.fitiavana.accounting.features.transactions.TransactionDao
import dev.fitiavana.accounting.features.accounts.Account
import dev.fitiavana.accounting.features.balances.AccountBalance
import dev.fitiavana.accounting.features.exchangerates.ExchangeRateCache
import dev.fitiavana.accounting.features.instruments.Instrument
import dev.fitiavana.accounting.features.transactions.Transaction
import dev.fitiavana.accounting.features.transactions.TransactionEntry
import dev.fitiavana.accounting.features.backup.BackupRepository
import dev.fitiavana.accounting.features.backup.RestoreResult
import dev.fitiavana.accounting.features.settings.AppSettings
import dev.fitiavana.accounting.features.settings.AppSettingsDao
import dev.fitiavana.accounting.features.templates.TemplateDao
import dev.fitiavana.accounting.features.templates.TemplateEntry
import dev.fitiavana.accounting.features.templates.TemplateModes
import dev.fitiavana.accounting.features.templates.TemplateSlots
import dev.fitiavana.accounting.features.templates.TransactionTemplate
import dev.fitiavana.accounting.db.AppDatabase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
class BackupRepositoryTest {

    private lateinit var database: AppDatabase
    private lateinit var accountDao: AccountDao
    private lateinit var instrumentDao: InstrumentDao
    private lateinit var transactionDao: TransactionDao
    private lateinit var balanceDao: AccountBalanceDao
    private lateinit var exchangeRateCacheDao: ExchangeRateCacheDao
    private lateinit var appSettingsDao: AppSettingsDao
    private lateinit var templateDao: TemplateDao
    private lateinit var alertDao: AlertDao
    private lateinit var monitorDao: MonitorDao
    private lateinit var bankAccountDao: BankAccountDao

    private val bankAccount = BankAccount("ba1", "BOA", -250L, 800L)
    private val bankTransaction = BankAccountTransaction("bt1", "ba1", -250L, "rent", 700L, 800L)

    private val monitor = Monitor(
        id = "cm1", label = "Vault", holderAddress = "0x" + "a".repeat(40), tokenAddress = "0x" + "b".repeat(40),
        tokenSymbol = "USDC", tokenDecimals = 6, threshold = "0.5", intervalMinutes = 30, createdAt = 700L
    )
    private lateinit var repository: BackupRepository

    private val alert = GainLossAlert(
        id = "al1", accountId = "acc1", type = AlertTypes.CROSSING_BELOW, thresholdPercent = -7.5, createdAt = 600L
    )

    private val instrument = Instrument(
        code = "BTC", note = "Bitcoin", type = "crypto", decimalPlaces = 8, coingeckoId = "bitcoin"
    )
    private val instrumentNoCoingeckoId = Instrument(code = "AR", note = "Ariary", type = "fiat")
    private val account = Account(
        id = "acc1", name = "Wallet", type = "asset",
        instrumentCode = "BTC", intermediaryInstrumentCode = "AR"
    )
    private val accountNoInstrument = Account(id = "acc2", name = "Cash", type = "asset")
    private val transaction = Transaction(
        id = "tx1", createdAt = 100L, transactionDatetime = 200L, note = "Buy"
    )
    private val entry = TransactionEntry(
        id = "entry1", transactionId = "tx1", accountId = "acc1",
        debitAmount = 500L, creditAmount = null,
        instrumentDebitAmount = 1L, instrumentCreditAmount = null,
        intermediaryDebitAmount = 500L, intermediaryCreditAmount = null
    )
    private val entryNoOptionalAmounts = TransactionEntry(
        id = "entry2", transactionId = "tx1", accountId = "acc2",
        debitAmount = null, creditAmount = 500L
    )
    private val balance = AccountBalance(
        accountId = "acc1", balance = 500L, instrumentBalance = 1L, intermediaryBalance = 500L,
        updatedAt = 300L, createdAt = 100L
    )
    private val rate = ExchangeRateCache(
        pairKey = "BTC:AR", instrumentCode = "BTC", intermediaryCode = "AR",
        rate = 12345.0, fetchedAt = 400L
    )
    private val appSettings = AppSettings(monthlyLivingExpenses = 150000L)
    private val template = TransactionTemplate(
        id = "tpl1", name = "Withdraw", mode = TemplateModes.TRANSFER, createdAt = 500L
    )
    private val templateEntryFrom = TemplateEntry(
        id = "te1", templateId = "tpl1", accountId = "acc1", slot = TemplateSlots.FROM, position = 0
    )
    private val templateEntryTo = TemplateEntry(
        id = "te2", templateId = "tpl1", accountId = "acc2", slot = TemplateSlots.TO, position = 1
    )

    @Before
    fun setUp() {
        database = mock()
        accountDao = mock()
        instrumentDao = mock()
        transactionDao = mock()
        balanceDao = mock()
        exchangeRateCacheDao = mock()
        appSettingsDao = mock()
        templateDao = mock()
        alertDao = mock()
        monitorDao = mock()
        bankAccountDao = mock()
        repository = BackupRepository(
            database, accountDao, instrumentDao, transactionDao, balanceDao,
            exchangeRateCacheDao, appSettingsDao, templateDao, alertDao, monitorDao, bankAccountDao, inlineTracker()
        )
        whenever(alertDao.getAllSync()).thenReturn(listOf(alert))
        whenever(monitorDao.getAllSync()).thenReturn(listOf(monitor))
        whenever(bankAccountDao.getAllAccountsSync()).thenReturn(listOf(bankAccount))
        whenever(bankAccountDao.getAllTransactionsSync()).thenReturn(listOf(bankTransaction))
        whenever(templateDao.getAllTemplatesSync()).thenReturn(listOf(template))
        whenever(templateDao.getAllEntriesSync()).thenReturn(listOf(templateEntryFrom, templateEntryTo))

        whenever(database.runInTransaction(any<Runnable>())).thenAnswer { invocation ->
            (invocation.arguments[0] as Runnable).run()
        }

        whenever(instrumentDao.getAllSync()).thenReturn(listOf(instrument, instrumentNoCoingeckoId))
        whenever(accountDao.getAllSync()).thenReturn(listOf(account, accountNoInstrument))
        whenever(transactionDao.getAllTransactionsSync()).thenReturn(listOf(transaction))
        whenever(transactionDao.getAllEntriesSync()).thenReturn(listOf(entry, entryNoOptionalAmounts))
        whenever(balanceDao.getAllSync()).thenReturn(listOf(balance))
        whenever(exchangeRateCacheDao.getAllSync()).thenReturn(listOf(rate))
        whenever(appSettingsDao.getSync()).thenReturn(appSettings)
    }

    // --- export ---

    @Test
    fun `export includes current schema version`() {
        val json = JSONObject(repository.export())
        assertEquals(AppDatabase.SCHEMA_VERSION, json.getInt("schemaVersion"))
    }

    @Test
    fun `export includes all rows from every table`() {
        val json = JSONObject(repository.export())
        assertEquals(2, json.getJSONArray("instruments").length())
        assertEquals(2, json.getJSONArray("accounts").length())
        assertEquals(1, json.getJSONArray("transactions").length())
        assertEquals(2, json.getJSONArray("transactionEntries").length())
        assertEquals(1, json.getJSONArray("accountBalances").length())
        assertEquals(1, json.getJSONArray("exchangeRateCache").length())
    }

    @Test
    fun `export omits null optional fields rather than writing them as null`() {
        val json = JSONObject(repository.export())
        val accountJson = json.getJSONArray("accounts").getJSONObject(1)
        assertEquals("acc2", accountJson.getString("id"))
        assertTrue(!accountJson.has("instrumentCode"))
    }

    @Test
    fun `export writes an account's APR and omits it when there is none`() {
        val earn = Account(id = "earn", name = "Earn", type = "asset", aprPercent = 5.5)
        whenever(accountDao.getAllSync()).thenReturn(listOf(earn, accountNoInstrument))

        val accounts = JSONObject(repository.export()).getJSONArray("accounts")

        assertEquals(5.5, accounts.getJSONObject(0).getDouble("aprPercent"), 0.0)
        assertTrue(!accounts.getJSONObject(1).has("aprPercent"))
    }

    @Test
    fun `restore round trip keeps an account's APR`() {
        val earn = Account(id = "earn", name = "Earn", type = "asset", aprPercent = 5.5)
        whenever(accountDao.getAllSync()).thenReturn(listOf(earn, accountNoInstrument))

        val result = repository.restore(repository.export())

        assertEquals(RestoreResult.Success, result)
        verify(accountDao).insertAll(listOf(earn, accountNoInstrument))
    }

    @Test
    fun `export writes an account's linked revenue account and omits it when there is none`() {
        val linked = Account(id = "linked", name = "Linked", type = "asset", linkedRevenueAccountId = "rev")
        whenever(accountDao.getAllSync()).thenReturn(listOf(linked, accountNoInstrument))

        val accounts = JSONObject(repository.export()).getJSONArray("accounts")

        assertEquals("rev", accounts.getJSONObject(0).getString("linkedRevenueAccountId"))
        assertTrue(!accounts.getJSONObject(1).has("linkedRevenueAccountId"))
    }

    @Test
    fun `restore round trip keeps an account's linked revenue account`() {
        val linked = Account(id = "linked", name = "Linked", type = "asset", linkedRevenueAccountId = "rev")
        whenever(accountDao.getAllSync()).thenReturn(listOf(linked, accountNoInstrument))

        val result = repository.restore(repository.export())

        assertEquals(RestoreResult.Success, result)
        verify(accountDao).insertAll(listOf(linked, accountNoInstrument))
    }

    @Test
    fun `restore round trip keeps an account's income on intermediary flag`() {
        val flagged = Account(
            id = "flagged", name = "Flagged", type = "asset", incomeOnIntermediary = true
        )
        whenever(accountDao.getAllSync()).thenReturn(listOf(flagged, accountNoInstrument))

        val result = repository.restore(repository.export())

        assertEquals(RestoreResult.Success, result)
        verify(accountDao).insertAll(listOf(flagged, accountNoInstrument))
    }

    @Test
    fun `export includes monthly living expenses from app settings`() {
        val json = JSONObject(repository.export())
        assertEquals(150000L, json.getJSONObject("appSettings").getLong("monthlyLivingExpenses"))
    }

    @Test
    fun `export omits appSettings key when no app settings exist yet`() {
        whenever(appSettingsDao.getSync()).thenReturn(null)
        val json = JSONObject(repository.export())
        assertTrue(!json.has("appSettings"))
    }

    // --- restore: round trip ---

    @Test
    fun `restore round trip reproduces exported data via insertAll calls`() {
        val exported = repository.export()
        val result = repository.restore(exported)

        assertEquals(RestoreResult.Success, result)
        verify(instrumentDao).insertAll(listOf(instrument, instrumentNoCoingeckoId))
        verify(accountDao).insertAll(listOf(account, accountNoInstrument))
        verify(transactionDao).insertAllTransactions(listOf(transaction))
        verify(transactionDao).insertAllEntries(listOf(entry, entryNoOptionalAmounts))
        verify(balanceDao).insertAll(listOf(balance))
        verify(exchangeRateCacheDao).insertAll(listOf(rate))
        verify(appSettingsDao).upsert(appSettings)
    }

    @Test
    fun `restore does not touch app settings when backup lacks appSettings key`() {
        val json = JSONObject(repository.export())
        json.remove("appSettings")

        val result = repository.restore(json.toString())

        assertEquals(RestoreResult.Success, result)
        verify(appSettingsDao, never()).upsert(any())
    }

    @Test
    fun `restore deletes children before parents and inserts parents before children`() {
        val exported = repository.export()
        repository.restore(exported)

        val order = inOrder(transactionDao, balanceDao, accountDao, exchangeRateCacheDao, instrumentDao)
        order.verify(transactionDao).deleteAllEntries()
        order.verify(transactionDao).deleteAll()
        order.verify(balanceDao).deleteAll()
        order.verify(accountDao).deleteAll()
        order.verify(exchangeRateCacheDao).deleteAll()
        order.verify(instrumentDao).deleteAll()
        order.verify(instrumentDao).insertAll(any())
        order.verify(accountDao).insertAll(any())
        order.verify(transactionDao).insertAllTransactions(any())
        order.verify(transactionDao).insertAllEntries(any())
        order.verify(balanceDao).insertAll(any())
        order.verify(exchangeRateCacheDao).insertAll(any())
    }

    // --- alerts ---

    @Test
    fun `export includes the alerts but not their device-local state`() {
        val json = JSONObject(repository.export())

        val alerts = json.getJSONArray("gainLossAlerts")
        assertEquals(1, alerts.length())
        assertEquals("al1", alerts.getJSONObject(0).getString("id"))
        assertEquals(-7.5, alerts.getJSONObject(0).getDouble("thresholdPercent"), 0.0)
        assertTrue(!json.has("alertStates"))
        verify(alertDao, never()).getAllStatesSync()
    }

    @Test
    fun `restore round trip reproduces the alerts`() {
        repository.restore(repository.export())

        verify(alertDao).insertAll(listOf(alert))
    }

    @Test
    fun `restore deletes alerts before accounts and inserts them after accounts`() {
        repository.restore(repository.export())

        val order = inOrder(alertDao, accountDao)
        order.verify(alertDao).deleteAll()
        order.verify(accountDao).deleteAll()
        order.verify(accountDao).insertAll(any())
        order.verify(alertDao).insertAll(any())
    }

    @Test
    fun `restore tolerates a backup without alerts`() {
        val json = JSONObject(repository.export())
        json.remove("gainLossAlerts")

        val result = repository.restore(json.toString())

        assertTrue(result is RestoreResult.Success)
        verify(alertDao).insertAll(emptyList())
    }

    // --- monitors ---

    @Test
    fun `export includes the monitors but not their device-local state`() {
        val json = JSONObject(repository.export())

        val monitors = json.getJSONArray("monitors")
        assertEquals(1, monitors.length())
        assertEquals("cm1", monitors.getJSONObject(0).getString("id"))
        assertEquals("0.5", monitors.getJSONObject(0).getString("threshold"))
        assertTrue(!json.has("monitorStates"))
        verify(monitorDao, never()).getAllStatesSync()
    }

    @Test
    fun `restore round trip reproduces the monitors`() {
        repository.restore(repository.export())

        verify(monitorDao).insertAll(listOf(monitor))
    }

    @Test
    fun `restore replaces the monitors`() {
        repository.restore(repository.export())

        val order = inOrder(monitorDao)
        order.verify(monitorDao).deleteAll()
        order.verify(monitorDao).insertAll(any())
    }

    @Test
    fun `restore tolerates a backup without monitors`() {
        val json = JSONObject(repository.export())
        json.remove("monitors")

        val result = repository.restore(json.toString())

        assertTrue(result is RestoreResult.Success)
        verify(monitorDao).insertAll(emptyList())
    }

    @Test
    fun `restore reads a monitor saved before there were types as a DeFi monitor`() {
        val json = JSONObject(repository.export())
        json.getJSONArray("monitors").getJSONObject(0).apply {
            remove("type")
            remove("side")
        }

        val result = repository.restore(json.toString())

        assertTrue(result is RestoreResult.Success)
        verify(monitorDao).insertAll(listOf(monitor.copy(type = Monitor.TYPE_DEFI, side = null)))
    }

    @Test
    fun `a P2P monitor keeps its type and side through export and restore`() {
        val p2p = monitor.copy(type = Monitor.TYPE_BINANCE_P2P, side = "SELL")
        whenever(monitorDao.getAllSync()).thenReturn(listOf(p2p))

        repository.restore(repository.export())

        verify(monitorDao).insertAll(listOf(p2p))
    }

    @Test
    fun `restore reads the monitors of a backup made under the old chainMonitors key`() {
        val json = JSONObject(repository.export())
        json.put("chainMonitors", json.remove("monitors"))

        val result = repository.restore(json.toString())

        assertTrue(result is RestoreResult.Success)
        verify(monitorDao).insertAll(listOf(monitor))
    }

    // --- bank accounts ---

    @Test
    fun `export includes the bank accounts and their transactions`() {
        val json = JSONObject(repository.export())

        val accounts = json.getJSONArray("bankAccounts")
        assertEquals(1, accounts.length())
        assertEquals("BOA", accounts.getJSONObject(0).getString("name"))
        assertEquals(-250L, accounts.getJSONObject(0).getLong("balance"))
        assertEquals(800L, accounts.getJSONObject(0).getLong("balanceDate"))
        val transactions = json.getJSONArray("bankAccountTransactions")
        assertEquals(1, transactions.length())
        assertEquals("ba1", transactions.getJSONObject(0).getString("accountId"))
        assertEquals(-250L, transactions.getJSONObject(0).getLong("amount"))
    }

    @Test
    fun `export omits the balance date of an account without transactions`() {
        whenever(bankAccountDao.getAllAccountsSync()).thenReturn(listOf(BankAccount("ba2", "Empty", 0, null)))

        val account = JSONObject(repository.export()).getJSONArray("bankAccounts").getJSONObject(0)

        assertTrue(!account.has("balanceDate"))
    }

    @Test
    fun `restore round trip reproduces the bank accounts and their transactions`() {
        repository.restore(repository.export())

        verify(bankAccountDao).insertAccounts(listOf(bankAccount))
        verify(bankAccountDao).insertTransactions(listOf(bankTransaction))
    }

    @Test
    fun `restore round trip keeps an account without balance date`() {
        val empty = BankAccount("ba2", "Empty", 0, null)
        whenever(bankAccountDao.getAllAccountsSync()).thenReturn(listOf(empty))

        repository.restore(repository.export())

        verify(bankAccountDao).insertAccounts(listOf(empty))
    }

    @Test
    fun `restore replaces the bank accounts, inserting accounts before their transactions`() {
        repository.restore(repository.export())

        val order = inOrder(bankAccountDao)
        order.verify(bankAccountDao).deleteAllAccounts()
        order.verify(bankAccountDao).insertAccounts(any())
        order.verify(bankAccountDao).insertTransactions(any())
    }

    @Test
    fun `restore tolerates a backup without bank accounts`() {
        val json = JSONObject(repository.export())
        json.remove("bankAccounts")
        json.remove("bankAccountTransactions")

        val result = repository.restore(json.toString())

        assertTrue(result is RestoreResult.Success)
        verify(bankAccountDao).insertAccounts(emptyList())
        verify(bankAccountDao).insertTransactions(emptyList())
    }

    // --- templates ---

    @Test
    fun `export includes templates and their entries`() {
        val json = JSONObject(repository.export())

        assertEquals(1, json.getJSONArray("transactionTemplates").length())
        assertEquals(2, json.getJSONArray("templateEntries").length())
        assertEquals("Withdraw", json.getJSONArray("transactionTemplates").getJSONObject(0).getString("name"))
        assertEquals(TemplateSlots.FROM, json.getJSONArray("templateEntries").getJSONObject(0).getString("slot"))
    }

    @Test
    fun `restore round trip reproduces templates and entries`() {
        val result = repository.restore(repository.export())

        assertEquals(RestoreResult.Success, result)
        verify(templateDao).insertTemplates(listOf(template))
        verify(templateDao).insertEntries(listOf(templateEntryFrom, templateEntryTo))
    }

    @Test
    fun `restore deletes templates before accounts and inserts them after accounts`() {
        repository.restore(repository.export())

        val order = inOrder(templateDao, accountDao)
        order.verify(templateDao).deleteAllEntries()
        order.verify(templateDao).deleteAllTemplates()
        order.verify(accountDao).deleteAll()
        order.verify(accountDao).insertAll(any())
        order.verify(templateDao).insertTemplates(any())
        order.verify(templateDao).insertEntries(any())
    }

    @Test
    fun `restore tolerates a backup without template arrays`() {
        val json = JSONObject(repository.export())
        json.remove("transactionTemplates")
        json.remove("templateEntries")

        val result = repository.restore(json.toString())

        assertEquals(RestoreResult.Success, result)
        verify(templateDao).insertTemplates(emptyList())
    }

    // --- restore: older backups ---

    @Test
    fun `restore of an older backup succeeds with an older version warning`() {
        val json = JSONObject(repository.export())
        json.put("schemaVersion", AppDatabase.SCHEMA_VERSION - 1)

        val result = repository.restore(json.toString())

        assertEquals(
            RestoreResult.SuccessFromOlderVersion(AppDatabase.SCHEMA_VERSION - 1, AppDatabase.SCHEMA_VERSION),
            result
        )
        verify(instrumentDao).insertAll(listOf(instrument, instrumentNoCoingeckoId))
        verify(accountDao).insertAll(listOf(account, accountNoInstrument))
    }

    @Test
    fun `restore of an older backup lacking newer account fields uses their defaults`() {
        val json = JSONObject(repository.export())
        json.put("schemaVersion", 21)
        val accounts = json.getJSONArray("accounts")
        for (i in 0 until accounts.length()) accounts.getJSONObject(i).remove("linkedRevenueAccountId")

        val result = repository.restore(json.toString())

        assertTrue(result is RestoreResult.SuccessFromOlderVersion)
        verify(accountDao).insertAll(listOf(account, accountNoInstrument))
    }

    // --- restore: schema mismatch ---

    @Test
    fun `restore with newer schema version returns SchemaMismatch`() {
        val json = JSONObject(repository.export())
        json.put("schemaVersion", AppDatabase.SCHEMA_VERSION + 1)

        val result = repository.restore(json.toString())

        assertEquals(RestoreResult.SchemaMismatch(AppDatabase.SCHEMA_VERSION + 1, AppDatabase.SCHEMA_VERSION), result)
    }

    @Test
    fun `restore with schema mismatch does not touch the database`() {
        val json = JSONObject(repository.export())
        json.put("schemaVersion", AppDatabase.SCHEMA_VERSION + 1)

        repository.restore(json.toString())

        verify(instrumentDao, never()).deleteAll()
        verify(instrumentDao, never()).insertAll(any())
    }

    // --- restore: malformed input ---

    @Test
    fun `restore with invalid JSON returns Error`() {
        val result = repository.restore("not valid json")
        assertTrue(result is RestoreResult.Error)
    }

    @Test
    fun `restore with missing schema version returns Error`() {
        val result = repository.restore("{}")
        assertTrue(result is RestoreResult.Error)
    }

    @Test
    fun `restore with missing table array returns Error`() {
        val json = JSONObject().put("schemaVersion", AppDatabase.SCHEMA_VERSION)
        val result = repository.restore(json.toString())
        assertTrue(result is RestoreResult.Error)
    }

    @Test
    fun `restore with malformed input does not touch the database`() {
        repository.restore("not valid json")
        verify(instrumentDao, never()).deleteAll()
    }
}
