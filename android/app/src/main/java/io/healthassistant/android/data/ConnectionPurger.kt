package io.healthassistant.android.data

import android.content.Context
import androidx.room.withTransaction
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.shared.data.TimelineCacheStore
import io.healthassistant.shared.data.cache.DocumentByteStore
import java.io.File

/**
 * Erases every on-device trace of one bridge connection: all connection-scoped
 * Room rows (observation, biomarker, examination, document, clinical-record,
 * notification, cache-meta, dose and supply caches), its outbox rows and the
 * staged `ha_uploads` bytes their `contentRef`s point at, its downloaded
 * `ha_docs` bytes and viewer copies, and its encrypted timeline snapshot.
 *
 * Only the named connection is touched — another patient's rows, bytes and
 * snapshot survive. The operation is idempotent so a revoked connection whose
 * first purge was interrupted can be retried.
 */
class ConnectionPurger(
    private val context: Context,
    private val db: ObservationDatabase,
    private val byteStore: DocumentByteStore,
    private val stagedFiles: StagedFileStore,
    private val timelineCache: TimelineCacheStore,
) {
    suspend fun purge(connectionId: String) {
        val documents = db.documentDao().documentsForConnection(connectionId)
        val uploads = db.outboxDao().forConnection(connectionId)

        uploads.forEach { upload ->
            upload.contentRef?.let(stagedFiles::delete)
            File(uploadsDir(), "${sanitize(upload.id)}.bin").delete()
        }
        DocumentPurge.purge(
            context,
            byteStore,
            documents.map { DocumentPurge.Target(it.id, it.filename) },
        )

        db.withTransaction {
            db.cacheDao().clearAll(connectionId)
            db.biomarkerDao().clear(connectionId)
            db.examinationDao().clearAll(connectionId)
            db.documentDao().clearAll(connectionId)
            db.clinicalRecordDao().clearMedications(connectionId)
            db.clinicalRecordDao().clearAllergies(connectionId)
            db.clinicalRecordDao().clearVaccines(connectionId)
            db.clinicalRecordDao().clearClinicalEvents(connectionId)
            db.notificationDao().clearAll(connectionId)
            db.cacheMetaDao().clear(connectionId)
            db.doseEventDao().clearAll(connectionId)
            db.supplyDao().clearAll(connectionId)
            db.outboxDao().deleteForConnection(connectionId)
        }

        timelineCache.clear(connectionId)
    }

    private fun uploadsDir(): File = File(context.applicationContext.filesDir, EncryptedStagedFileStore.DIR_NAME)

    private fun sanitize(id: String): String = id.map { c -> if (c.isLetterOrDigit() || c in "-_") c else '_' }.joinToString("").take(80)
}
