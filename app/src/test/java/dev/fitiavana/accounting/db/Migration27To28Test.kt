package dev.fitiavana.accounting.db

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Version 28 renames the chain monitor tables to `monitors` / `monitor_states` (the feature now
 * covers more than chain balances). Room refuses to open a migrated database whose tables differ
 * from the entities, so both tables are compared with the ones Room generates for a fresh one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
class Migration27To28Test {

    private lateinit var context: Context
    private lateinit var generated: AppDatabase
    private val openDatabases = mutableListOf<SupportSQLiteDatabase>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        generated = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        generated.close()
        openDatabases.forEach { it.close() }
    }

    /** A bare version 27 database: the old monitor tables (built by their own migration) and sync_meta. */
    private fun version27Database(): SupportSQLiteDatabase {
        val db = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(27) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        ).writableDatabase.also { openDatabases += it }
        AppDatabase.MIGRATION_24_25.migrate(db)
        db.execSQL(
            "CREATE TABLE `sync_meta` (`kind` TEXT NOT NULL, `id` TEXT NOT NULL, " +
                "`stampTime` INTEGER NOT NULL, `stampDevice` TEXT NOT NULL, " +
                "`deleted` INTEGER NOT NULL, PRIMARY KEY(`kind`, `id`))"
        )
        return db
    }

    private fun columns(db: SupportSQLiteDatabase, table: String): List<List<String>> =
        db.query("PRAGMA table_info(`$table`)").use { c ->
            val rows = mutableListOf<List<String>>()
            while (c.moveToNext()) {
                // name, type, notnull, pk position
                rows += listOf(c.getString(1), c.getString(2), c.getString(3), c.getString(5))
            }
            rows.sortedBy { it[0] }
        }

    private fun foreignKeys(db: SupportSQLiteDatabase, table: String): List<List<String>> =
        db.query("PRAGMA foreign_key_list(`$table`)").use { c ->
            val rows = mutableListOf<List<String>>()
            while (c.moveToNext()) {
                // referenced table, from, to, on delete
                rows += listOf(c.getString(2), c.getString(3), c.getString(4), c.getString(6))
            }
            rows
        }

    private fun tableExists(db: SupportSQLiteDatabase, table: String): Boolean =
        db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = '$table'").use { it.count > 0 }

    private fun insertOldMonitor(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO `chain_monitors` VALUES ('m1', 'Acres', '0xabc', '0xdef', 'USDC', 6, '0.5', 30, 1000)"
        )
        db.execSQL("INSERT INTO `chain_monitor_states` VALUES ('m1', 1, 'sig', 2000, '0.25')")
        db.execSQL("INSERT INTO `sync_meta` VALUES ('CHAIN_MONITOR', 'm1', 3000, 'dev', 0)")
        db.execSQL("INSERT INTO `sync_meta` VALUES ('ACCOUNT', 'a1', 3000, 'dev', 0)")
    }

    @Test
    fun `a version 27 database gets the tables Room expects`() {
        val db = version27Database()

        AppDatabase.MIGRATION_27_28.migrate(db)

        val room = generated.openHelper.writableDatabase
        for (table in listOf("monitors", "monitor_states")) {
            val expected = columns(room, table)
            assertTrue(table, expected.isNotEmpty())
            assertEquals(table, expected, columns(db, table))
            assertEquals(table, foreignKeys(room, table), foreignKeys(db, table))
        }
        assertTrue(!tableExists(db, "chain_monitors"))
        assertTrue(!tableExists(db, "chain_monitor_states"))
    }

    @Test
    fun `existing monitors and their states keep their values`() {
        val db = version27Database()
        insertOldMonitor(db)

        AppDatabase.MIGRATION_27_28.migrate(db)

        db.query("SELECT id, label, holderAddress, tokenAddress, tokenSymbol, tokenDecimals, threshold, intervalMinutes, createdAt FROM monitors").use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals("Acres", c.getString(1))
            assertEquals("0xabc", c.getString(2))
            assertEquals("USDC", c.getString(4))
            assertEquals("0.5", c.getString(6))
            assertEquals(30, c.getInt(7))
            assertEquals(1000L, c.getLong(8))
        }
        db.query("SELECT monitorId, armed, signature, lastCheckedAt, lastBalance FROM monitor_states").use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals("m1", c.getString(0))
            assertEquals(1, c.getInt(1))
            assertEquals("0.25", c.getString(4))
        }
    }

    @Test
    fun `existing monitors become DeFi monitors without a side`() {
        val db = version27Database()
        insertOldMonitor(db)

        AppDatabase.MIGRATION_27_28.migrate(db)

        db.query("SELECT type, side FROM monitors").use { c ->
            c.moveToFirst()
            assertEquals("DEFI", c.getString(0))
            assertTrue(c.isNull(1))
        }
    }

    @Test
    fun `the sync version of a monitor moves to the new kind and other kinds are untouched`() {
        val db = version27Database()
        insertOldMonitor(db)

        AppDatabase.MIGRATION_27_28.migrate(db)

        val kinds = db.query("SELECT kind, id FROM sync_meta ORDER BY kind").use { c ->
            val rows = mutableListOf<Pair<String, String>>()
            while (c.moveToNext()) rows += c.getString(0) to c.getString(1)
            rows
        }
        assertEquals(listOf("ACCOUNT" to "a1", "MONITOR" to "m1"), kinds)
    }

    @Test
    fun `deleting a monitor still cascades to its state`() {
        val db = version27Database()
        insertOldMonitor(db)
        AppDatabase.MIGRATION_27_28.migrate(db)
        db.execSQL("PRAGMA foreign_keys = ON")

        db.execSQL("DELETE FROM `monitors` WHERE id = 'm1'")

        db.query("SELECT COUNT(*) FROM monitor_states").use { c ->
            c.moveToFirst()
            assertEquals(0, c.getInt(0))
        }
    }

    @Test
    fun `the schema version is at least 28`() {
        assertTrue(AppDatabase.SCHEMA_VERSION >= 28)
    }
}
