package io.healthassistant.android.data

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.room.withTransaction
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.android.work.PushRegistration
import io.healthassistant.shared.data.TimelineCacheStore
import io.healthassistant.shared.data.cache.DocumentByteStore
import java.io.File

/** PHI-bearing state that lives outside Room and must leave with a purge. */
interface ConnectionPurgeSideEffects {
    suspend fun clearReminderCache()

    suspend fun clearPushRegistration()

    fun cancelNotifications()
}

/** The Android implementation of every non-Room purge step. */
class AndroidConnectionPurgeSideEffects(
    context: Context,
) : ConnectionPurgeSideEffects {
    private val appContext = context.applicationContext

    override suspend fun clearReminderCache() {
        MedicationReminderRepository(appContext).clearCachedSchedules()
    }

    override suspend fun clearPushRegistration() {
        runCatching { PushRegistration.unregister(appContext) }
        PushDeviceStore(appContext).clear()
    }

    override fun cancelNotifications() {
        NotificationManagerCompat.from(appContext).cancelAll()
    }
}

/**
 * Erases every on-device trace of one bridge connection: all connection-scoped
 * Room rows (observation, biomarker, examination, document, clinical-record,
 * notification, cache-meta, dose and supply caches), its outbox rows and the
 * staged `ha_uploads` bytes their `contentRef`s point at, its downloaded
 * `ha_docs` bytes and viewer copies, its encrypted timeline snapshot, the
 * plaintext medication-reminder cache, posted notifications and the push
 * registration.
 *
 * Only the named connection is touched. The operation is idempotent so a
 * revoked connection whose first purge was interrupted can be retried.
 */
class ConnectionPurger(
    private val context: Context,
    private val db: ObservationDatabase,
    private val byteStore: DocumentByteStore,
    private val stagedFiles: StagedFileStore,
    private val timelineCache: TimelineCacheStore,
    private val sideEffects: ConnectionPurgeSideEffects,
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
            documents.map { DocumentPurge.Target(it.id) },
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
        sideEffects.clearReminderCache()
        sideEffects.cancelNotifications()
        sideEffects.clearPushRegistration()
    }

    private fun uploadsDir(): File = File(context.applicationContext.filesDir, EncryptedStagedFileStore.DIR_NAME)

    private fun sanitize(id: String): String = id.map { c -> if (c.isLetterOrDigit() || c in "-_") c else '_' }.joinToString("").take(80)
}
