package dev.fitiavana.accounting.features.sync

import dev.fitiavana.accounting.features.FormatException
import dev.fitiavana.accounting.features.accounts.Account
import dev.fitiavana.accounting.features.accounts.AccountTypes
import dev.fitiavana.accounting.features.accounts.LiquidityLevels
import dev.fitiavana.accounting.features.instruments.Instrument
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Synchronises instruments and accounts with business-app, with the server as one more peer of the
 * P2P merge ([SyncRepository.applyRecords]). Calls are blocking: use them off the main thread. One
 * synchronisation runs at a time.
 *
 * The server ignores a record whose stamp is not newer than its own, so sending too much is
 * harmless and sending too little loses changes: a record is sent whenever its stamp in `sync_meta`
 * differs from the one the server last acknowledged (`server_sync_meta`).
 */
class BusinessSyncRepository(
    private val tracker: ChangeTracker,
    private val sync: SyncRepository,
    private val acknowledged: ServerSyncMetaDao,
    private val settings: BusinessSyncSettingsStore,
    private val api: BusinessSyncApi,
    private val deviceId: () -> String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val running = AtomicBoolean(false)

    /** The records of one request. */
    private class Outgoing(val instruments: List<Versioned<Instrument>>, val accounts: List<Versioned<Account>>)

    /** The result of this attempt (also kept in the settings), or null when another one is running. */
    fun sync(): BusinessSyncResult? {
        if (!running.compareAndSet(false, true)) return null
        try {
            return run().also { settings.lastResult = it }
        } finally {
            running.set(false)
        }
    }

    private fun run(): BusinessSyncResult {
        val url = settings.apiUrl
        val token = settings.token
        if (url == null || token == null) return result(BusinessSyncStatus.NOT_CONFIGURED)
        val device = deviceId()
        if (device == SERVER_DEVICE) {
            return result(BusinessSyncStatus.BAD_REQUEST, "The device id cannot be '$SERVER_DEVICE'")
        }

        var outgoing = outgoing()
        var since = settings.cursor
        val rejected = mutableListOf<Rejection>()
        while (true) {
            val body = BusinessSyncJson.request(device, since, outgoing.instruments, outgoing.accounts)
            val response = when (val reply = api.post(url, token, body)) {
                is BusinessSyncReply.Failed -> return result(BusinessSyncStatus.UNAVAILABLE, reply.message)
                is BusinessSyncReply.Http -> return failed(reply.code)
                is BusinessSyncReply.Body -> try {
                    BusinessSyncJson.response(reply.json)
                } catch (e: FormatException) {
                    return result(BusinessSyncStatus.APPLY_FAILED, e.message)
                }
            }
            val applied = apply(response, outgoing)
            if (applied is ApplyResult.Rejected) return result(BusinessSyncStatus.APPLY_FAILED, applied.message)
            // After the commit: if the app dies in between, the same page is read again, which is harmless.
            settings.cursor = response.cursor
            rejected += response.rejected
            if (!response.hasMore) return result(BusinessSyncStatus.SYNCED, rejected = rejected)
            if (response.cursor <= since) {
                return result(BusinessSyncStatus.APPLY_FAILED, "The server says there is more but did not move its cursor")
            }
            since = response.cursor
            outgoing = Outgoing(emptyList(), emptyList())
        }
    }

    private fun failed(code: Int) = when (code) {
        401 -> result(BusinessSyncStatus.TOKEN_REJECTED)
        400 -> result(BusinessSyncStatus.BAD_REQUEST, "The server refused the request (HTTP 400)")
        else -> result(BusinessSyncStatus.UNAVAILABLE, "HTTP $code")
    }

    private fun result(status: BusinessSyncStatus, message: String? = null, rejected: List<Rejection> = emptyList()) =
        BusinessSyncResult(now(), status, rejected, message)

    /** The live and deleted records whose stamp is not the one the server acknowledged. */
    private fun outgoing(): Outgoing {
        val snapshot = stamped()
        val known = acknowledged.all().associate { it.key() to it.stamp() }
        val changed = snapshot.meta.filter { (key, meta) -> known[key] != meta.stamp }
        val instruments = snapshot.data.instruments.associateBy { it.code }
        val accounts = snapshot.data.accounts.associateBy { it.id }
        return Outgoing(
            instruments = changed.filterKeys { it.kind == SyncKind.INSTRUMENT }
                .map { (key, meta) -> Versioned(key.id, meta.stamp, if (meta.deleted) null else instruments[key.id]) },
            accounts = changed.filterKeys { it.kind == SyncKind.ACCOUNT }
                .map { (key, meta) -> Versioned(key.id, meta.stamp, if (meta.deleted) null else accounts[key.id]) },
        )
    }

    /** The local state, in which a record from before sync existed gets a first real stamp (the server needs one). */
    private fun stamped(): SyncSnapshot = tracker.inTransaction {
        val snapshot = sync.snapshot()
        val unstamped = snapshot.meta.filter { (key, meta) ->
            (key.kind == SyncKind.INSTRUMENT || key.kind == SyncKind.ACCOUNT) && !meta.deleted && meta.stamp == NO_STAMP
        }.keys
        if (unstamped.isEmpty()) {
            snapshot
        } else {
            unstamped.groupBy({ it.kind }, { it.id }).forEach { (kind, ids) -> tracker.touch(kind, ids) }
            sync.snapshot()
        }
    }

    private fun apply(response: BusinessSyncResponse, outgoing: Outgoing): ApplyResult {
        try {
            response.instruments.forEach { it.row?.let(::validate) }
            response.accounts.forEach { it.row?.let(::validate) }
        } catch (e: IllegalArgumentException) {
            return ApplyResult.Rejected(e.message ?: "A record of the server is not valid")
        }
        val meta = response.instruments.associate { RecordKey(SyncKind.INSTRUMENT, it.key) to Meta(it.stamp, it.row == null) } +
            response.accounts.associate { RecordKey(SyncKind.ACCOUNT, it.key) to Meta(it.stamp, it.row == null) }
        return sync.applyRecords(
            instruments = response.instruments.mapNotNull { it.row },
            accounts = response.accounts.mapNotNull { it.row },
            meta = meta,
        ) {
            val taken = (outgoing.instruments.map { RecordKey(SyncKind.INSTRUMENT, it.key) to it.stamp } +
                outgoing.accounts.map { RecordKey(SyncKind.ACCOUNT, it.key) to it.stamp })
                .filter { (key, _) -> response.rejected.none { it.matches(key) } }
            // What the server sent is what it holds now, even where this device then kept a newer version.
            val received = meta.map { (key, value) -> key to value.stamp }
            acknowledged.upsert((taken + received).map { (key, stamp) -> ServerSyncMetaRow.of(key, stamp) })
        }
    }

    /** Account ids are UUIDs in any case, so the server may spell one differently from this device. */
    private fun Rejection.matches(key: RecordKey): Boolean = when (kind) {
        "instrument" -> key.kind == SyncKind.INSTRUMENT && id == key.id
        "account" -> key.kind == SyncKind.ACCOUNT && id.equals(key.id, ignoreCase = true)
        else -> false
    }

    private fun validate(instrument: Instrument) {
        require(instrument.type in INSTRUMENT_TYPES) { "The server sent the instrument ${instrument.code} of unknown type '${instrument.type}'" }
        require(instrument.decimalPlaces in 0..MAX_DECIMAL_PLACES) { "The server sent the instrument ${instrument.code} with ${instrument.decimalPlaces} decimal places" }
    }

    private fun validate(account: Account) {
        require(account.type in AccountTypes.VALUES) { "The server sent an account of unknown type '${account.type}'" }
        require(account.liquidityLevel == null || account.liquidityLevel in LiquidityLevels.VALUES) {
            "The server sent an account with unknown liquidity level '${account.liquidityLevel}'"
        }
        require(account.aprPercent == null || account.aprPercent >= 0) { "The server sent an account with a negative APR" }
    }

    private companion object {
        /** The device the server stamps its own changes with. */
        const val SERVER_DEVICE = "server"
        const val MAX_DECIMAL_PLACES = 18
        val NO_STAMP = Stamp(0, "")
        val INSTRUMENT_TYPES = setOf("currency", Instrument.TYPE_CRYPTOCURRENCY, "stock")
    }
}
