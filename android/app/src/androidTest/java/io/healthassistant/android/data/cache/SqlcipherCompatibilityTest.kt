package io.healthassistant.android.data.cache

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 16 KB page-size workstream — proves the SQLCipher swap kept the encrypted
 * database readable. The asset is a real `ha_observations`-schema database
 * created by `net.zetetic:android-database-sqlcipher:4.5.4` (the library shipped
 * before the move to `net.zetetic:sqlcipher-android:4.21.0`); it is opened here
 * with the new library and the same passphrase, with no plaintext fallback.
 */
@RunWith(AndroidJUnit4::class)
class SqlcipherCompatibilityTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @After
    fun cleanUp() {
        context.deleteDatabase(LEGACY_DB)
        context.deleteDatabase(FRESH_DB)
    }

    @Test
    fun databaseCreatedByLegacyLibraryOpensWithNewLibrary() {
        System.loadLibrary("sqlcipher")
        context.deleteDatabase(LEGACY_DB)
        val destination = context.getDatabasePath(LEGACY_DB)
        InstrumentationRegistry.getInstrumentation().context.assets.open(LEGACY_ASSET).use { input ->
            destination.outputStream().use { input.copyTo(it) }
        }
        assertEncrypted(destination)

        val database = open(LEGACY_DB)
        runBlocking {
            val row = database.cacheMetaDao().get("compat-connection", "compat-domain")
            assertEquals(42, row?.rowCount)
            assertEquals(1_700_000_000_000L, row?.lastSuccessAtEpochMs)
        }
        database.close()
    }

    @Test
    fun databaseSurvivesCreateCloseReopen() {
        System.loadLibrary("sqlcipher")
        context.deleteDatabase(FRESH_DB)
        val database = open(FRESH_DB)
        try {
            runBlocking {
                database.cacheMetaDao().record(
                    connectionId = "fresh-connection",
                    domain = "fresh-domain",
                    successAtEpochMs = 1_800_000_000_000L,
                    error = null,
                    rowCount = 7,
                )
            }
        } finally {
            database.close()
        }
        val file = context.getDatabasePath(FRESH_DB)
        assertEncrypted(file)

        val reopened = open(FRESH_DB)
        try {
            runBlocking {
                val row = reopened.cacheMetaDao().get("fresh-connection", "fresh-domain")
                assertEquals(7, row?.rowCount)
                assertEquals(1_800_000_000_000L, row?.lastSuccessAtEpochMs)
            }
        } finally {
            reopened.close()
        }
    }

    private fun open(name: String): ObservationDatabase =
        Room
            .databaseBuilder(context, ObservationDatabase::class.java, name)
            .openHelperFactory(SupportOpenHelperFactory(PASSPHRASE))
            .build()

    private fun assertEncrypted(file: File) {
        assertEquals(true, file.isFile)
        val header = file.inputStream().use { it.readNBytes(16) }
        assertFalse(String(header, Charsets.US_ASCII).startsWith("SQLite format 3"))
    }

    private companion object {
        const val LEGACY_DB = "sqlcipher-compat-legacy.db"
        const val FRESH_DB = "sqlcipher-compat-fresh.db"
        const val LEGACY_ASSET = "sqlcipher-compat-legacy.db"
        val PASSPHRASE = "phase-c-compat-fixture-passphrase".toByteArray()
    }
}
