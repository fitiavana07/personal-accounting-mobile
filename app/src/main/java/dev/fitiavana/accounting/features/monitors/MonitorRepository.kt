package dev.fitiavana.accounting.features.monitors

import androidx.lifecycle.LiveData
import dev.fitiavana.accounting.features.sync.ChangeTracker
import dev.fitiavana.accounting.features.sync.RecordKey
import dev.fitiavana.accounting.features.sync.SyncKind
import dev.fitiavana.accounting.network.p2p.P2pSide
import java.util.UUID

/** Saves, lists and deletes monitors. Writes are synchronous: use them off the main thread. */
class MonitorRepository(
    private val dao: MonitorDao,
    private val tracker: ChangeTracker,
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) {
    fun getAll(): LiveData<List<Monitor>> = dao.getAll()

    fun getAllSync(): List<Monitor> = dao.getAllSync()

    fun get(id: String): Monitor? = dao.getSync(id)

    /** Device-local detection state: never stamped, synced or backed up. */
    fun getStatesSync(): List<MonitorState> = dao.getAllStatesSync()

    fun saveStates(states: List<MonitorState>) = dao.upsertStates(states)

    fun create(
        label: String,
        holderAddress: String,
        tokenAddress: String,
        tokenSymbol: String,
        tokenDecimals: Int,
        threshold: String,
        intervalMinutes: Int
    ): Monitor {
        val monitor = Monitor(
            idGenerator(), label, holderAddress, tokenAddress, tokenSymbol, tokenDecimals,
            threshold, intervalMinutes, clock()
        )
        save(monitor)
        return monitor
    }

    /** A Binance P2P monitor: the address and token columns are unused, [Monitor.P2P_UNIT] is the unit. */
    fun createP2p(label: String, side: P2pSide, threshold: String, intervalMinutes: Int): Monitor {
        val monitor = Monitor(
            idGenerator(), label, "", "", Monitor.P2P_UNIT, 0, threshold, intervalMinutes, clock(),
            Monitor.TYPE_BINANCE_P2P, side.name
        )
        save(monitor)
        return monitor
    }

    fun update(monitor: Monitor) = save(monitor)

    fun delete(id: String) = tracker.inTransaction {
        tracker.deleted(listOf(RecordKey(SyncKind.MONITOR, id)))
        dao.delete(id)
    }

    private fun save(monitor: Monitor) = tracker.inTransaction {
        dao.insert(monitor)
        tracker.touch(SyncKind.MONITOR, monitor.id)
    }
}
