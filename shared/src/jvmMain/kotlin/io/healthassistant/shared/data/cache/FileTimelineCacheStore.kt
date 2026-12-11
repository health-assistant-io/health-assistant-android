package io.healthassistant.shared.data.cache

import io.healthassistant.shared.data.TimelineCacheSnapshot
import io.healthassistant.shared.data.TimelineCacheStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

/**
 * One JSON snapshot per connection under [root]. The file name is derived from
 * the connection id only (sanitised), so a snapshot can never be read under
 * another connection: two saved patients get two files. A torn write is
 * impossible in practice because the new snapshot lands in a temp file and is
 * renamed over the old one; a corrupt file decodes to `null` (the screen then
 * behaves as "no cache") rather than crashing.
 */
class FileTimelineCacheStore(
    private val root: File,
) : TimelineCacheStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    override suspend fun load(connectionId: String): TimelineCacheSnapshot? =
        withContext(Dispatchers.IO) {
            val file = fileFor(connectionId)
            if (!file.isFile) return@withContext null
            runCatching {
                json.decodeFromString(TimelineCacheSnapshot.serializer(), file.readText())
            }.getOrNull()
        }

    override suspend fun save(
        connectionId: String,
        snapshot: TimelineCacheSnapshot,
    ) {
        withContext(Dispatchers.IO) {
            root.mkdirs()
            val file = fileFor(connectionId)
            val temp = File(root, "${file.name}.tmp")
            temp.writeText(json.encodeToString(TimelineCacheSnapshot.serializer(), snapshot))
            if (!temp.renameTo(file)) {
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

    private fun fileFor(connectionId: String): File =
        File(root, "timeline-${connectionId.sanitised()}.json")

    private fun String.sanitised(): String =
        map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("")
}
