package dev.fitiavana.accounting.ui.home

import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import dev.fitiavana.accounting.features.accounts.Account
import dev.fitiavana.accounting.features.accounts.AccountRepository
import dev.fitiavana.accounting.features.alerts.AlertCheckManager
import dev.fitiavana.accounting.features.balances.AccountBalance
import dev.fitiavana.accounting.features.balances.BalanceRepository
import dev.fitiavana.accounting.features.monitors.MonitorCheckManager
import dev.fitiavana.accounting.features.monitors.MonitorRow
import dev.fitiavana.accounting.features.exchangerates.ExchangeRateCache
import dev.fitiavana.accounting.features.exchangerates.ExchangeRateRepository
import dev.fitiavana.accounting.features.exchangerates.RateRefresher
import dev.fitiavana.accounting.features.exchangerates.RefreshResult
import dev.fitiavana.accounting.features.instruments.Instrument
import dev.fitiavana.accounting.features.instruments.InstrumentRepository
import dev.fitiavana.accounting.features.p2pprices.P2pPriceRepository
import dev.fitiavana.accounting.features.p2pprices.P2pPrices
import dev.fitiavana.accounting.network.p2p.P2pPaymentMethod
import dev.fitiavana.accounting.features.reports.BalanceSheetBuilder
import dev.fitiavana.accounting.features.reports.IncomeStatementBuilder
import dev.fitiavana.accounting.features.settings.AppSettingsRepository
import dev.fitiavana.accounting.ui.common.ReportDisplayRow
import dev.fitiavana.accounting.ui.common.ReportPresenter
import dev.fitiavana.accounting.ui.reports.ReportPeriodSelector

class HomeViewModel(
    private val balanceRepository: BalanceRepository,
    private val accountRepository: AccountRepository,
    private val instrumentRepository: InstrumentRepository,
    private val exchangeRateRepository: ExchangeRateRepository,
    private val settingsRepository: AppSettingsRepository,
    private val p2pPriceRepository: P2pPriceRepository,
    private val rateRefresher: RateRefresher,
    private val alertCheckManager: AlertCheckManager,
    private val monitorCheckManager: MonitorCheckManager
) : ViewModel() {

    private val balances: LiveData<List<AccountBalance>> =
        balanceRepository.getAll()
    private val accounts: LiveData<List<Account>> = accountRepository.getAll()
    private val instruments: LiveData<List<Instrument>> =
        instrumentRepository.getAll()
    private val rates: LiveData<List<ExchangeRateCache>> =
        exchangeRateRepository.getAllCached()

    private val monthlyNetIncomesLiveData = MutableLiveData<List<Long>>(emptyList())
    val monthlyNetIncomes: LiveData<List<Long>> = monthlyNetIncomesLiveData

    private val p2pPricesLiveData = MutableLiveData<P2pPrices?>(null)
    val p2pPrices: LiveData<P2pPrices?> = p2pPricesLiveData

    private val monitorRowsLiveData = MutableLiveData<List<MonitorRow>>(emptyList())
    val monitorRows: LiveData<List<MonitorRow>> = monitorRowsLiveData

    val homeItems = MediatorLiveData<List<HomeItem>>().apply {
        var latestBalances: List<AccountBalance> = emptyList()
        var latestAccounts: List<Account> = emptyList()
        var latestInstruments: Map<String, Instrument> = emptyMap()
        var latestRates: Map<String, ExchangeRateCache> = emptyMap()
        var latestPinnedAccountId: String? = null

        fun update() {
            value = HomeItemBuilder.build(
                latestBalances,
                latestAccounts,
                latestInstruments,
                latestRates,
                latestPinnedAccountId
            )
        }

        addSource(settingsRepository.observe()) { settings ->
            latestPinnedAccountId = settings?.pinnedAccountId
            update()
        }

        addSource(balances) { b ->
            latestBalances = b ?: emptyList()
            update()
        }
        addSource(accounts) { a ->
            latestAccounts = a ?: emptyList()
            update()
        }
        addSource(instruments) { i ->
            latestInstruments = (i ?: emptyList()).associateBy { it.code }
            update()
        }
        addSource(rates) { r ->
            latestRates = (r ?: emptyList()).associateBy { it.pairKey }
            update()
        }
    }

    val balanceSheetRows = MediatorLiveData<List<ReportDisplayRow>>().apply {
        var latestBalances: List<AccountBalance> = emptyList()
        var latestAccounts: List<Account> = emptyList()

        fun update() {
            value = ReportPresenter.present(
                BalanceSheetBuilder.build(
                    latestAccounts,
                    latestBalances
                )
            )
        }

        addSource(balances) { b ->
            latestBalances = b ?: emptyList()
            update()
        }
        addSource(accounts) { a ->
            latestAccounts = a ?: emptyList()
            update()
        }
    }

    val assetSlices = MediatorLiveData<List<AssetSlice>>().apply {
        var latestBalances: List<AccountBalance> = emptyList()
        var latestAccounts: List<Account> = emptyList()

        fun update() {
            value =
                AssetSliceBuilder.assetSlices(latestAccounts, latestBalances)
        }

        addSource(balances) { b ->
            latestBalances = b ?: emptyList()
            update()
        }
        addSource(accounts) { a ->
            latestAccounts = a ?: emptyList()
            update()
        }
    }

    val liquiditySlices = MediatorLiveData<List<AssetSlice>>().apply {
        var latestBalances: List<AccountBalance> = emptyList()
        var latestAccounts: List<Account> = emptyList()

        fun update() {
            value =
                LiquiditySliceBuilder.liquiditySlices(latestAccounts, latestBalances)
        }

        addSource(balances) { b ->
            latestBalances = b ?: emptyList()
            update()
        }
        addSource(accounts) { a ->
            latestAccounts = a ?: emptyList()
            update()
        }
    }

    val emergencyFund = MediatorLiveData<EmergencyFundInfo>().apply {
        var latestBalances: List<AccountBalance> = emptyList()
        var latestAccounts: List<Account> = emptyList()
        var latestMonthlyExpenses = 0L

        fun update() {
            value = EmergencyFundBuilder.build(
                LiquidAssetsBuilder.totalLiquidAssets(latestAccounts, latestBalances),
                latestMonthlyExpenses
            )
        }

        addSource(balances) { b ->
            latestBalances = b ?: emptyList()
            update()
        }
        addSource(accounts) { a ->
            latestAccounts = a ?: emptyList()
            update()
        }
        addSource(settingsRepository.observe()) { settings ->
            latestMonthlyExpenses = settings?.monthlyLivingExpenses ?: 0L
            update()
        }
    }

    val incomeToExpenses = MediatorLiveData<IncomeToExpensesInfo>().apply {
        var latestMonthlyNetIncomes: List<Long> = emptyList()
        var latestMonthlyExpenses = 0L

        fun update() {
            value = IncomeToExpensesBuilder.build(
                latestMonthlyNetIncomes,
                latestMonthlyExpenses
            )
        }

        addSource(monthlyNetIncomes) { list ->
            latestMonthlyNetIncomes = list ?: emptyList()
            update()
        }
        addSource(settingsRepository.observe()) { settings ->
            latestMonthlyExpenses = settings?.monthlyLivingExpenses ?: 0L
            update()
        }
    }

    val metrics = MediatorLiveData<HomeMetrics>().apply {
        var latestBalances: List<AccountBalance> = emptyList()
        var latestAccounts: List<Account> = emptyList()
        var latestEmergencyFundPercent = 100
        var latestMonthlyExpenses = 0L
        var latestMonthlyNetIncomes: List<Long> = emptyList()

        fun update() {
            value = HomeMetricsBuilder.build(
                latestAccounts,
                latestBalances,
                latestEmergencyFundPercent,
                latestMonthlyExpenses,
                latestMonthlyNetIncomes
            )
        }

        addSource(balances) { b ->
            latestBalances = b ?: emptyList()
            update()
        }
        addSource(accounts) { a ->
            latestAccounts = a ?: emptyList()
            update()
        }
        addSource(emergencyFund) { info ->
            latestEmergencyFundPercent = info?.sixMonthPercent ?: 100
            latestMonthlyExpenses = info?.monthlyExpenses ?: 0L
            update()
        }
        addSource(monthlyNetIncomes) { list ->
            latestMonthlyNetIncomes = list ?: emptyList()
            update()
        }
    }

    /**
     * Net income for each of the last 6 full calendar months (see
     * [ReportPeriodSelector.lastNFullMonths]), oldest first. Synchronous —
     * callers must invoke this off the main thread.
     */
    fun computeMonthlyNetIncomesSync(): List<Long> {
        val accounts = accountRepository.getAllSync()
        val earliest = balanceRepository.getTransactionDateRange()?.first
        val months = ReportPeriodSelector.lastNFullMonths(
            System.currentTimeMillis(),
            6,
            earliest
        )
        return months.map { ym ->
            val periodBalances = balanceRepository.computeBalancesBetween(
                ReportPeriodSelector.startOfMonthMillis(ym.year, ym.month),
                ReportPeriodSelector.endOfMonthMillis(ym.year, ym.month)
            )
            IncomeStatementBuilder.netIncome(accounts, periodBalances)
        }
    }

    /** Recomputes and publishes [monthlyNetIncomes]. Synchronous — callers must invoke this off the main thread. */
    fun refreshMonthlyNetIncomesSync() {
        monthlyNetIncomesLiveData.postValue(computeMonthlyNetIncomesSync())
    }

    /** Fetches and publishes [p2pPrices]. Synchronous — callers must invoke this off the main thread. */
    fun refreshP2pPrices() {
        p2pPricesLiveData.postValue(p2pPriceRepository.fetch())
    }

    /**
     * Reads every monitor's balance now (notifying the ones that went above their threshold) and publishes
     * [monitorRows]; a failed check still publishes the last known balances. Synchronous — callers must invoke
     * this off the main thread.
     */
    fun refreshMonitors() {
        try {
            monitorCheckManager.check(true)
        } catch (e: Exception) {
            Log.w(TAG, "Monitor check failed", e)
        }
        monitorRowsLiveData.postValue(monitorCheckManager.rows())
    }

    /**
     * Publishes [monitorRows] from the saved states, with no network: for when the monitors may have changed
     * elsewhere (added or edited on their screen). Synchronous — callers must invoke this off the main thread.
     */
    fun reloadMonitorRows() {
        monitorRowsLiveData.postValue(monitorCheckManager.rows())
    }

    /** Payment methods P2P ads can be filtered on. Synchronous — may hit the network; call off the main thread. */
    fun getPaymentMethods(): List<P2pPaymentMethod> = p2pPriceRepository.getPaymentMethods()

    /** Identifier of the payment method currently filtered on, null when unfiltered. */
    fun getSelectedPaymentMethod(): String? = p2pPriceRepository.getSelectedMethod()

    /** Filters P2P prices on [identifier] (null = all methods), remembers it and refreshes. Call off the main thread. */
    fun selectPaymentMethod(identifier: String?) {
        p2pPriceRepository.selectMethod(identifier)
        refreshP2pPrices()
    }

    /** Synchronous — callers must invoke this off the main thread. */
    fun setMonthlyLivingExpenses(amount: Long) =
        settingsRepository.setMonthlyLivingExpenses(amount)

    /** Pins the account first in the gains/losses, or unpins it if it already is. Synchronous — callers must invoke this off the main thread. */
    fun togglePin(accountId: String) = settingsRepository.togglePin(accountId)

    /** Synchronous — callers must invoke this off the main thread. */
    fun refreshRates(): RefreshResult {
        refreshMonthlyNetIncomesSync()
        val result = rateRefresher.refresh()
        // A failing alert check must not hide the refresh result from the screen.
        try {
            alertCheckManager.check()
        } catch (e: Exception) {
            Log.w(TAG, "Gain/loss alert check failed", e)
        }
        return result
    }

    private companion object {
        const val TAG = "HomeViewModel"
    }
}
