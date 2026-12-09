package io.healthassistant.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.cache.ObservationDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileOutputStream

/**
 * BUG-012 — the plaintext → encrypted outbox migration must never delete the
 * authoritative old outbox before the rows are safely copied. A corrupt or
 * short-schema file leaves the file in place, does not mark the migration done,
 * and is retried on the next launch.
 */
@RunWith(RobolectricTestRunner::class)
class DatabaseMigratorTest {
    @get:Rule
    val tmpFolder: TemporaryFolder = TemporaryFolder.builder().assureDeletion().build()

    private lateinit var context: Context
    private var db: ObservationDatabase? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        db?.close()
    }

    private fun dataStore() =
        PreferenceDataStoreFactory.create(produceFile = { File(tmpFolder.newFolder(), "migrator_test.preferences_pb") })

    private fun oldOutboxFile(): File = context.getDatabasePath(DatabaseMigrator.OLD_OUTBOX)

    private fun writeLegacyOutbox(vararg rows: LegacyRow) {
        val file = oldOutboxFile()
        file.parentFile?.mkdirs()
        file.delete()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { legacy ->
            legacy.execSQL(
                "CREATE TABLE outbox (" +
                    "id TEXT PRIMARY KEY, method TEXT, path TEXT, payload BLOB, lane TEXT, " +
                    "content_ref TEXT, status TEXT, attempts INTEGER, next_attempt_at INTEGER, " +
                    "created_at INTEGER, dead_reason TEXT)",
            )
            rows.forEach { row ->
                legacy.insert(
                    "outbox",
                    null,
                    ContentValues().apply {
                        put("id", row.id)
                        put("method", "POST")
                        put("path", "/sync")
                        put("payload", ByteArray(0))
                        put("lane", row.lane)
                        putNull("content_ref")
                        put("status", row.status)
                        put("attempts", 0)
                        put("next_attempt_at", 0L)
                        put("created_at", 7L)
                        putNull("dead_reason")
                    },
                )
            }
        }
    }

    private fun roomDb(): ObservationDatabase =
        Room
            .inMemoryDatabaseBuilder(context, ObservationDatabase::class.java)
            .allowMainThreadQueries()
            .build()
            .also { db = it }

    @Test
    fun `a corrupt old outbox survives and is retried on the next launch`() =
        runBlocking {
            val store = dataStore()
            val file = oldOutboxFile()
            file.parentFile?.mkdirs()
            FileOutputStream(file).use { it.write("this is not a sqlite database".toByteArray()) }

            DatabaseMigrator.migrateIfNeeded(context, dataStore = store) {
                error("the DAO must not open before a clean read")
            }

            assertTrue("a failed read must not delete the authoritative outbox", file.exists())
            assertFalse("a failed read must not mark the migration done", DatabaseMigrator.isDone(store))

            // Next launch: the file is now valid, so the retry copies it.
            writeLegacyOutbox(LegacyRow("row-1", "DEFAULT", "PENDING"))
            val db = roomDb()
            DatabaseMigrator.migrateIfNeeded(context, dataStore = store) { db.outboxDao() }

            assertNotNull("the retry must copy the row", db.outboxDao().get("row-1"))
            assertFalse("a clean copy deletes the plaintext file", file.exists())
            assertTrue("a clean copy marks the migration done", DatabaseMigrator.isDone(store))
        }

    @Test
    fun `an unknown lane fails the whole migration instead of dropping the row`() =
        runBlocking {
            val store = dataStore()
            writeLegacyOutbox(LegacyRow("row-1", "FUTURE_LANE", "PENDING"))

            DatabaseMigrator.migrateIfNeeded(context, dataStore = store) {
                error("the DAO must not be reached on an unknown enum")
            }

            assertTrue("the authoritative row must stay on disk", oldOutboxFile().exists())
            assertFalse("an unreadable row must not mark the migration done", DatabaseMigrator.isDone(store))
        }

    @Test
    fun `a missing old outbox is a clean success`() =
        runBlocking {
            val store = dataStore()

            DatabaseMigrator.migrateIfNeeded(context, dataStore = store) {
                error("a fresh install must not open the DAO")
            }

            assertFalse(oldOutboxFile().exists())
            assertTrue("a fresh install is done without touching Room", DatabaseMigrator.isDone(store))
        }

    private data class LegacyRow(
        val id: String,
        val lane: String,
        val status: String,
    )
}
