package dev.fitiavana.accounting.features.sync

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Query
import androidx.room.Upsert

/**
 * The stamp business-app last acknowledged for one record (the server counterpart of [SyncMetaRow]).
 * A record is sent again whenever its stamp in `sync_meta` differs from this one.
 */
@Entity(tableName = "server_sync_meta", primaryKeys = ["kind", "id"])
data class ServerSyncMetaRow(
    val kind: SyncKind,
    val id: String,
    val stampTime: Long,
    val stampDevice: String,
) {
    fun key() = RecordKey(kind, id)

    fun stamp() = Stamp(stampTime, stampDevice)

    companion object {
        fun of(key: RecordKey, stamp: Stamp) = ServerSyncMetaRow(key.kind, key.id, stamp.time, stamp.deviceId)
    }
}

@Dao
interface ServerSyncMetaDao {
    @Query("SELECT * FROM server_sync_meta")
    fun all(): List<ServerSyncMetaRow>

    @Upsert
    fun upsert(rows: List<ServerSyncMetaRow>)

    @Query("DELETE FROM server_sync_meta")
    fun deleteAll()
}
