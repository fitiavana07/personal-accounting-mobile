package dev.fitiavana.accounting.features.sync

import dev.fitiavana.accounting.features.accounts.Account
import dev.fitiavana.accounting.features.backup.accountFromJson
import dev.fitiavana.accounting.features.backup.instrumentFromJson
import dev.fitiavana.accounting.features.backup.toJson
import dev.fitiavana.accounting.features.backup.toJsonArray
import dev.fitiavana.accounting.features.boolean
import dev.fitiavana.accounting.features.instruments.Instrument
import dev.fitiavana.accounting.features.long
import dev.fitiavana.accounting.features.obj
import dev.fitiavana.accounting.features.rows
import dev.fitiavana.accounting.features.string
import org.json.JSONObject

/** A record as business-app sees it: its [key] (instrument code or account id), its [stamp], and the row, null for a tombstone. */
data class Versioned<T>(val key: String, val stamp: Stamp, val row: T?)

/** A record of the request that business-app did not take. */
data class Rejection(val kind: String, val id: String, val reason: String, val message: String)

data class BusinessSyncResponse(
    val cursor: Long,
    val hasMore: Boolean,
    val instruments: List<Versioned<Instrument>>,
    val accounts: List<Versioned<Account>>,
    val rejected: List<Rejection>,
)

/** The JSON of `POST /api/sync/v1`: the shapes of the backup rows plus a `stamp`, tombstones carrying only their key. */
object BusinessSyncJson {
    fun request(
        deviceId: String,
        since: Long,
        instruments: List<Versioned<Instrument>>,
        accounts: List<Versioned<Account>>,
    ): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("since", since)
        put("instruments", instruments.toJsonArray { record(it, "code") { row -> row.toJson().withoutLocalOnlyFields() } })
        put("accounts", accounts.toJsonArray { record(it, "id") { row -> row.toJson() } })
    }

    fun response(json: JSONObject): BusinessSyncResponse = BusinessSyncResponse(
        cursor = json.long("cursor"),
        hasMore = json.boolean("hasMore"),
        instruments = json.records("instruments", "code") { instrumentFromJson(it.withNote()) },
        accounts = json.records("accounts", "id") { accountFromJson(it) },
        rejected = if (json.has("rejected")) json.rows("rejected") {
            Rejection(string("kind"), string("id"), string("reason"), string("message"))
        } else emptyList(),
    )

    /** `coingeckoId` and `stockApiSymbol` are not on the wire: they stay on this device. */
    private fun JSONObject.withoutLocalOnlyFields() = apply {
        remove("coingeckoId")
        remove("stockApiSymbol")
    }

    private fun JSONObject.withNote() = apply { if (!has("note")) put("note", "") }

    private fun <T> record(item: Versioned<T>, keyName: String, rowJson: (T) -> JSONObject): JSONObject {
        val json = item.row?.let(rowJson) ?: JSONObject().apply {
            put(keyName, item.key)
            put("deleted", true)
        }
        return json.put("stamp", JSONObject().put("time", item.stamp.time).put("device", item.stamp.deviceId))
    }

    private fun <T> JSONObject.records(key: String, keyName: String, row: (JSONObject) -> T): List<Versioned<T>> =
        if (!has(key)) emptyList() else rows(key) {
            val stamp = obj("stamp").let { Stamp(it.long("time"), it.string("device")) }
            if (has("deleted") && boolean("deleted")) Versioned(string(keyName), stamp, null)
            else row(this).let { Versioned(string(keyName), stamp, it) }
        }
}
