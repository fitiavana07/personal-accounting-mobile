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
 * Version 29 adds `server_sync_meta` (the stamps business-app acknowledged). Room refuses to open a
 * migrated database whose tables differ from the entities, so the table is compared with the one
 * Room generates for a fresh database.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
class Migration28To29Test {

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

    private fun version28Database(): SupportSQLiteDatabase =
        FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(28) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        ).writableDatabase.also { openDatabases += it }

    private fun columns(db: SupportSQLiteDatabase, table: String): List<List<String>> =
        db.query("PRAGMA table_info(`$table`)").use { c ->
            val rows = mutableListOf<List<String>>()
            while (c.moveToNext()) {
                // name, type, notnull, pk position
                rows += listOf(c.getString(1), c.getString(2), c.getString(3), c.getString(5))
            }
            rows.sortedBy { it[0] }
        }

    @Test
    fun `a version 28 database gets the table Room expects`() {
        val db = version28Database()

        AppDatabase.MIGRATION_28_29.migrate(db)

        val expected = columns(generated.openHelper.writableDatabase, "server_sync_meta")
        assertTrue(expected.isNotEmpty())
        assertEquals(expected, columns(db, "server_sync_meta"))
    }

    @Test
    fun `the migration can run twice`() {
        val db = version28Database()

        AppDatabase.MIGRATION_28_29.migrate(db)
        AppDatabase.MIGRATION_28_29.migrate(db)

        assertTrue(columns(db, "server_sync_meta").isNotEmpty())
    }

    @Test
    fun `the schema version is at least 29`() {
        assertTrue(AppDatabase.SCHEMA_VERSION >= 29)
    }
}
