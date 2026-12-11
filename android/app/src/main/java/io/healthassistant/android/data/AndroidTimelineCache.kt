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

/** The file-level encryption seam; the production codec is [AndroidTimelineFileCodec]. */
interface TimelineFileCodec {
    fun write(
        file: File,
        bytes: ByteArray,
    )

    fun read(file: File): ByteArray
}

/** AES-256-GCM via [EncryptedFile] and the app's `ha_db_master_key`. */
class AndroidTimelineFileCodec(
    context: Context,
) : TimelineFileCodec {
    private val appContext = context.applicationContext

    override fun write(
        file: File,
        bytes: ByteArray,
    ) {
        encryptedFile(file).openFileOutput().use { it.write(bytes) }
    }

    override fun read(file: File): ByteArray = encryptedFile(file).openFileInput().use { it.readBytes() }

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
}

/** One encrypted JSON snapshot per connection under `filesDir/timeline_cache`. */
class EncryptedTimelineCacheStore(
    context: Context,
    private val codec: TimelineFileCodec = AndroidTimelineFileCodec(context),
) : TimelineCacheStore {
    private val dir = File(context.applicationContext.filesDir, AndroidTimelineCache.DIR)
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
                val text = codec.read(file).decodeToString()
                json.decodeFromString(TimelineCacheSnapshot.serializer(), text)
            }.getOrNull()
        }

    override suspend fun save(
        connectionId: String,
        snapshot: TimelineCacheSnapshot,
    ) {
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            val file = fileFor(connectionId)
            val temp = File(dir, "${file.name}.tmp")
            val bytes = json.encodeToString(TimelineCacheSnapshot.serializer(), snapshot).encodeToByteArray()
            codec.write(temp, bytes)
            if (!temp.renameTo(file)) {
                // A rename over an existing file can fail on some providers;
                // keep the old snapshot until the new one is in place.
                if (file.delete() && temp.renameTo(file)) return@withContext
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
        }
    }

    override suspend fun clear(connectionId: String) {
        withContext(Dispatchers.IO) {
            fileFor(connectionId).delete()
        }
    }

    private fun fileFor(connectionId: String): File = File(dir, "timeline-${connectionId.sanitised()}.bin")

    private fun String.sanitised(): String =
        map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("").take(80)
}
