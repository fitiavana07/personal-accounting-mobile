package dev.fitiavana.accounting.features.sync

import dev.fitiavana.accounting.db.AppDatabase
import dev.fitiavana.accounting.db.inMemoryDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
class ServerSyncMetaDaoTest {
    private lateinit var db: AppDatabase
    private lateinit var dao: ServerSyncMetaDao

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        dao = db.serverSyncMetaDao()
    }

    @After
    fun tearDown() = db.close()

    private fun row(kind: SyncKind, id: String, time: Long, device: String = "a") =
        ServerSyncMetaRow.of(RecordKey(kind, id), Stamp(time, device))

    @Test
    fun `a row converts to its key and stamp`() {
        val row = row(SyncKind.ACCOUNT, "a1", 5, "dev")

        assertEquals(RecordKey(SyncKind.ACCOUNT, "a1"), row.key())
        assertEquals(Stamp(5, "dev"), row.stamp())
    }

    @Test
    fun `upsert inserts new rows and replaces existing ones by kind and id`() {
        dao.upsert(listOf(row(SyncKind.ACCOUNT, "x", 1), row(SyncKind.INSTRUMENT, "x", 1)))

        dao.upsert(listOf(row(SyncKind.ACCOUNT, "x", 9, "b")))

        val all = dao.all().associate { it.key() to it.stamp() }
        assertEquals(2, all.size)
        assertEquals(Stamp(9, "b"), all.getValue(RecordKey(SyncKind.ACCOUNT, "x")))
        assertEquals(Stamp(1, "a"), all.getValue(RecordKey(SyncKind.INSTRUMENT, "x")))
    }

    @Test
    fun `deleteAll empties the table`() {
        dao.upsert(listOf(row(SyncKind.ACCOUNT, "x", 1)))

        dao.deleteAll()

        assertTrue(dao.all().isEmpty())
    }
}
