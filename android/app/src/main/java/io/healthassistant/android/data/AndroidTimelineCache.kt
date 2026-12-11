package io.healthassistant.android.data

import android.content.Context
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import io.healthassistant.shared.data.TimelineCacheSnapshot
import io.healthassistant.shared.data.TimelineCacheStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The device cache for the per-connection timeline pages. Timeline rows are a
 * projection of the record (document file names included), so the snapshot is
 * encrypted at rest with the same Keystore-backed AES-256-GCM master key the
 * databases and staged uploads use, and it is deleted with the connection.
 */
object AndroidTimelineCache {
    const val DIR = "timeline_cache"

    fun store(context: Context): TimelineCacheStore = EncryptedTimelineCacheStore(context)
}

/** One encrypted JSON snapshot per connection under `filesDir/timeline_cache`. */
class EncryptedTimelineCacheStore(
    context: Context,
) : TimelineCacheStore {
    private val appContext = context.applicationContext
    private val dir = File(appContext.filesDir, AndroidTimelineCache.DIR)
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

    override suspend fun load(connectionId: String): TimelineCacheSnapshot? =
        withContext(Dispatchers.IO) {
            val file = fileFor(connectionId)
            if (!file.isFile) return@withContext null
            runCatching {
                val text = encryptedFile(file).openFileInput().use { it.readBytes().decodeToString() }
                json.decodeFromString(TimelineCacheSnapshot.serializer(), text)
            }.getOrNull()
        }

    override suspend fun save(
        connectionId: String,
        snapshot: TimelineCacheSnapshot,
    ) {
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            val bytes = json.encodeToString(TimelineCacheSnapshot.serializer(), snapshot).encodeToByteArray()
            encryptedFile(fileFor(connectionId)).openFileOutput().use { it.write(bytes) }
        }
    }

    override suspend fun clear(connectionId: String) {
        withContext(Dispatchers.IO) {
            fileFor(connectionId).delete()
        }
    }

    private fun fileFor(connectionId: String): File = File(dir, "timeline-${connectionId.sanitised()}.bin")

    private fun encryptedFile(file: File): EncryptedFile =
        EncryptedFile
            .Builder(
                appContext,
                file,
                MasterKey
                    .Builder(appContext, EncryptedStagedFileStore.MASTER_KEY_ALIAS)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build(),
                EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB,
            ).build()

    private fun String.sanitised(): String =
        map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("").take(80)
}
