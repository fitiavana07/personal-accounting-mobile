package dev.fitiavana.accounting.features.monitors

import androidx.lifecycle.LiveData
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface MonitorDao {

    @Query("SELECT * FROM monitors ORDER BY createdAt")
    fun getAll(): LiveData<List<Monitor>>

    @Query("SELECT * FROM monitors ORDER BY createdAt")
    fun getAllSync(): List<Monitor>

    @Query("SELECT * FROM monitors WHERE id = :id")
    fun getSync(id: String): Monitor?

    /** Replacing is safe: an edited monitor keeps its id and its state is re-checked against its signature. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(monitor: Monitor)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertAll(monitors: List<Monitor>)

    @Query("DELETE FROM monitors WHERE id = :id")
    fun delete(id: String)

    @Query("DELETE FROM monitors")
    fun deleteAll()

    @Query("SELECT * FROM monitor_states")
    fun getAllStatesSync(): List<MonitorState>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertStates(states: List<MonitorState>)
}
