package dev.fitiavana.accounting

import android.content.Context
import androidx.annotation.VisibleForTesting
import dev.fitiavana.accounting.db.AppDatabase
import dev.fitiavana.accounting.features.accounts.AccountRepository
import dev.fitiavana.accounting.features.alerts.AlarmManagerAlertScheduler
import dev.fitiavana.accounting.features.alerts.AlertCheckManager
import dev.fitiavana.accounting.features.alerts.AlertRepository
import dev.fitiavana.accounting.features.alerts.AndroidAlertNotifier
import dev.fitiavana.accounting.features.monitors.AlarmManagerMonitorScheduler
import dev.fitiavana.accounting.features.monitors.AndroidMonitorNotifier
import dev.fitiavana.accounting.features.bankaccounts.BankAccountRepository
import dev.fitiavana.accounting.features.monitors.MonitorCheckManager
import dev.fitiavana.accounting.features.monitors.MonitorRepository
import dev.fitiavana.accounting.features.monitors.P2pPriceSource
import dev.fitiavana.accounting.network.evm.HttpErc20BalanceFetcher
import dev.fitiavana.accounting.features.backup.AlarmManagerBackupScheduler
import dev.fitiavana.accounting.features.backup.AutoBackupManager
import dev.fitiavana.accounting.features.backup.BackupRepository
import dev.fitiavana.accounting.features.backup.SharedPreferencesBackupPrefsStore
import dev.fitiavana.accounting.features.balances.BalanceRepository
import dev.fitiavana.accounting.features.changelog.AssetChangelogSource
import dev.fitiavana.accounting.features.changelog.ChangelogRepository
import dev.fitiavana.accounting.features.cexprices.CexPriceRepository
import dev.fitiavana.accounting.features.cexprices.SharedPreferencesCexPairStore
import dev.fitiavana.accounting.features.exchangerates.ExchangeRateRepository
import dev.fitiavana.accounting.features.exchangerates.RateRefresher
import dev.fitiavana.accounting.features.instruments.InstrumentRepository
import dev.fitiavana.accounting.features.p2pprices.P2pPriceRepository
import dev.fitiavana.accounting.features.p2pprices.SharedPreferencesP2pFilterStore
import dev.fitiavana.accounting.features.reports.SharedPreferencesTrendVisibilityStore
import dev.fitiavana.accounting.features.settings.AppSettingsRepository
import dev.fitiavana.accounting.features.sync.ChangeTracker
import dev.fitiavana.accounting.features.sync.SyncCoordinator
import dev.fitiavana.accounting.features.sync.SyncIdentity
import dev.fitiavana.accounting.features.sync.SyncRepository
import dev.fitiavana.accounting.features.sync.WifiDiscoveryChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import dev.fitiavana.accounting.features.sync.BusinessSyncRepository
import dev.fitiavana.accounting.features.sync.BusinessSyncSettingsStore
import dev.fitiavana.accounting.features.sync.OkHttpBusinessSyncApi
import dev.fitiavana.accounting.features.cloudbackup.AlarmManagerCloudBackupScheduler
import dev.fitiavana.accounting.features.cloudbackup.AndroidCloudBackupNotifier
import dev.fitiavana.accounting.features.cloudbackup.CloudBackupManager
import dev.fitiavana.accounting.features.cloudbackup.CloudBackupRepository
import dev.fitiavana.accounting.features.cloudbackup.ConnectivityNetworkChecker
import dev.fitiavana.accounting.features.crypto.SecretCipher
import dev.fitiavana.accounting.features.cloudbackup.SharedPreferencesCloudBackupStore
import dev.fitiavana.accounting.features.cloudbackup.openCloudFolder
import dev.fitiavana.accounting.features.crypto.openSecretCipher
import dev.fitiavana.accounting.features.sync.SyncSettingsStore
import dev.fitiavana.accounting.features.templates.TemplateRepository
import dev.fitiavana.accounting.features.transactions.TransactionRepository
import java.io.File
import dev.fitiavana.accounting.network.Api19HttpClients
import dev.fitiavana.accounting.network.CoinGeckoClient
import dev.fitiavana.accounting.network.YahooFinanceClient
import dev.fitiavana.accounting.network.cex.HttpCexPriceFetcher
import dev.fitiavana.accounting.network.p2p.HttpP2pPriceFetcher
import okhttp3.OkHttpClient

/**
 * Builds each repository once from the shared [AppDatabase] instance. Activities and
 * Fragments pull repositories from here instead of constructing them from DAOs inline.
 */
class AppContainer private constructor(context: Context) {
    private val database = AppDatabase.getInstance(context)

    val syncSettingsStore = SyncSettingsStore(
        context.getSharedPreferences(SyncSettingsStore.PREFS_NAME, Context.MODE_PRIVATE)
    )

    /** Versions every local write for P2P sync; the device id is read once, as the first write needs it. */
    val changeTracker = ChangeTracker.forDatabase(database, syncSettingsStore.deviceId())

    val accountRepository = AccountRepository(database.accountDao(), changeTracker)
    val instrumentRepository =
        InstrumentRepository(database.instrumentDao(), database.accountDao(), changeTracker)
    val transactionRepository =
        TransactionRepository(database.transactionDao(), changeTracker)
    val balanceRepository = BalanceRepository(
        database.accountDao(),
        database.accountBalanceDao(),
        database.transactionDao()
    )
    private val httpClient = httpClientFactory()

    val exchangeRateRepository = ExchangeRateRepository(
        database.exchangeRateCacheDao(),
        CoinGeckoClient(httpClient),
        YahooFinanceClient(httpClient)
    )
    val rateRefresher = RateRefresher(
        balanceRepository, accountRepository, instrumentRepository, exchangeRateRepository
    )
    val alertRepository = AlertRepository(database.alertDao(), changeTracker)
    val alertCheckManager = AlertCheckManager(
        alertRepository,
        balanceRepository,
        accountRepository,
        instrumentRepository,
        exchangeRateRepository,
        rateRefresher,
        AndroidAlertNotifier(context),
        AlarmManagerAlertScheduler(context)
    )
    val monitorRepository = MonitorRepository(database.monitorDao(), changeTracker)
    val bankAccountRepository = BankAccountRepository(database.bankAccountDao(), changeTracker)
    val erc20BalanceFetcher = HttpErc20BalanceFetcher(client = httpClient)
    val cexPriceRepository = CexPriceRepository(
        HttpCexPriceFetcher.createAll(httpClient),
        SharedPreferencesCexPairStore(
            context.getSharedPreferences(SharedPreferencesCexPairStore.PREFS_NAME, Context.MODE_PRIVATE)
        )
    )
    val p2pPriceRepository = P2pPriceRepository(
        HttpP2pPriceFetcher(client = httpClient),
        SharedPreferencesP2pFilterStore(
            context.getSharedPreferences(SharedPreferencesP2pFilterStore.PREFS_NAME, Context.MODE_PRIVATE)
        )
    )
    val monitorCheckManager = MonitorCheckManager(
        monitorRepository,
        erc20BalanceFetcher,
        P2pPriceSource { side -> p2pPriceRepository.fetchTopPrice(side) },
        AndroidMonitorNotifier(context),
        AlarmManagerMonitorScheduler(context)
    )
    val trendVisibilityStore = SharedPreferencesTrendVisibilityStore(
        context.getSharedPreferences(SharedPreferencesTrendVisibilityStore.PREFS_NAME, Context.MODE_PRIVATE)
    )
    val changelogRepository = ChangelogRepository(AssetChangelogSource(context.assets))
    val settingsRepository = AppSettingsRepository(database.appSettingsDao(), changeTracker)
    val backupRepository = BackupRepository(
        database,
        database.accountDao(),
        database.instrumentDao(),
        database.transactionDao(),
        database.accountBalanceDao(),
        database.exchangeRateCacheDao(),
        database.appSettingsDao(),
        database.templateDao(),
        database.alertDao(),
        database.monitorDao(),
        database.bankAccountDao(),
        changeTracker
    )
    val templateRepository = TemplateRepository(database.templateDao(), changeTracker)

    val syncRepository = SyncRepository(
        tracker = changeTracker,
        metaDao = database.syncMetaDao(),
        syncDao = database.syncDao(),
        instrumentDao = database.instrumentDao(),
        accountDao = database.accountDao(),
        transactionDao = database.transactionDao(),
        templateDao = database.templateDao(),
        alertDao = database.alertDao(),
        monitorDao = database.monitorDao(),
        bankAccountDao = database.bankAccountDao(),
        appSettingsDao = database.appSettingsDao(),
        schemaVersion = AppDatabase.SCHEMA_VERSION,
        recalculateBalances = balanceRepository::recalculateAll
    )

    private val syncIdentity = SyncIdentity.forBuild()

    /** Finds the user's other devices on the Wi-Fi and keeps the ledger in step, while the app is on screen. */
    val syncCoordinator = SyncCoordinator(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        repository = syncRepository,
        settings = syncSettingsStore,
        changes = changeTracker.changes,
        identity = syncIdentity,
        newChannel = WifiDiscoveryChannels(context, syncIdentity)::open
    )

    val autoBackupManager = AutoBackupManager(
        export = backupRepository::export,
        backupDir = {
            // App-specific external dir needs no permission; fall back to internal storage if unmounted.
            context.getExternalFilesDir(AUTO_BACKUP_DIR) ?: File(context.filesDir, AUTO_BACKUP_DIR)
        },
        store = SharedPreferencesBackupPrefsStore(
            context.getSharedPreferences(SharedPreferencesBackupPrefsStore.PREFS_NAME, Context.MODE_PRIVATE)
        ),
        scheduler = AlarmManagerBackupScheduler(context)
    )

    val businessSyncSettings = BusinessSyncSettingsStore(
        context.getSharedPreferences(BusinessSyncSettingsStore.PREFS_NAME, Context.MODE_PRIVATE),
        secretCipherFactory("business_sync_token")
    )

    /** Keeps instruments and accounts in step with business-app, over the same shared HTTP client as the other fetchers. */
    val businessSyncRepository = BusinessSyncRepository(
        tracker = changeTracker,
        sync = syncRepository,
        acknowledged = database.serverSyncMetaDao(),
        settings = businessSyncSettings,
        api = OkHttpBusinessSyncApi(httpClient),
        deviceId = syncSettingsStore::deviceId
    )

    val cloudBackupStore = SharedPreferencesCloudBackupStore(
        context.getSharedPreferences(SharedPreferencesCloudBackupStore.PREFS_NAME, Context.MODE_PRIVATE),
        secretCipherFactory("cloud_backup_passphrase")
    )

    val cloudBackupRepository = CloudBackupRepository(cloudBackupStore) { uri -> openCloudFolder(context.contentResolver, uri) }

    val cloudBackupManager = CloudBackupManager(
        export = backupRepository::export,
        repository = cloudBackupRepository,
        store = cloudBackupStore,
        scheduler = AlarmManagerCloudBackupScheduler(context),
        network = ConnectivityNetworkChecker(context),
        notifier = AndroidCloudBackupNotifier(context),
        restore = backupRepository::restore,
        // Per build, so a debug install pointed at the release folder never prunes release backups.
        filePrefix = if (BuildConfig.DEBUG) "accounting_dev_cloud_backup_" else "accounting_cloud_backup_"
    )

    companion object {
        private const val AUTO_BACKUP_DIR = "backups"

        /** Builds the client every price/rate fetcher shares; unit tests swap in an offline one before the container exists. */
        @Volatile
        @VisibleForTesting
        var httpClientFactory: () -> OkHttpClient = Api19HttpClients::build

        /** Opens the cipher that seals the Cloud Backup passphrase; unit tests swap in one that needs no AndroidKeyStore. */
        @Volatile
        @VisibleForTesting
        var secretCipherFactory: (String) -> SecretCipher = ::openSecretCipher

        @Volatile
        private var instance: AppContainer? = null

        fun getInstance(context: Context): AppContainer {
            return instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }
}
