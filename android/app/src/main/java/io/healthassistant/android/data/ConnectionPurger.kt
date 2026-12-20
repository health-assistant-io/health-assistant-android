package io.healthassistant.android.data

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.room.withTransaction
import io.healthassistant.android.alerts.AlertRulesRepository
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.android.work.MedicationReminderScheduler
import io.healthassistant.android.work.PushRegistration
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.data.ServerFeatureCache
import io.healthassistant.shared.data.TimelineCacheStore
import io.healthassistant.shared.data.cache.DocumentByteStore
import io.healthassistant.shared.onboarding.ConnectionCredential
import java.io.File

/** PHI-bearing state that lives outside Room and must leave with a purge. */
interface ConnectionPurgeSideEffects {
    suspend fun clearReminderCache(connectionId: String)

    suspend fun purgeAlertRules(connectionId: String)

    suspend fun clearPushRegistration(connectionId: String)

    fun cancelReminders(connectionId: String)

    fun cancelNotifications(connectionId: String)

    suspend fun clearDeviceCatalog(connectionId: String) {}
}

/**
 * Re-register the explicit surviving connection, never whatever `load()`
 * happens to return while the purged credential is still present.
 */
internal suspend fun refreshSurvivorTarget(
    plan: PushRegistrationPlan,
    credentialFor: (String) -> ConnectionCredential?,
    refresh: suspend (ConnectionCredential) -> Unit,
): Boolean {
    val id = plan.refreshSurvivorId ?: return false
    val credential = credentialFor(id) ?: return false
    refresh(credential)
    return true
}

/** What to do with the shared push endpoint after one connection is purged. */
internal data class PushRegistrationPlan(
    val refreshSurvivorId: String?,
    val clearInstall: Boolean,
)

/** Decide the push cleanup from the credentials that survive the purge. */
internal fun planPushRegistrationAfterPurge(
    credentials: List<ConnectionCredential>,
    activeId: String?,
    purgedId: String,
): PushRegistrationPlan {
    val survivors = credentials.filterNot { it.integrationId == purgedId }
    val survivor = survivors.firstOrNull { it.integrationId == activeId } ?: survivors.firstOrNull()
    return PushRegistrationPlan(
        refreshSurvivorId = survivor?.integrationId,
        clearInstall = survivors.isEmpty(),
    )
}

/** The Android implementation of every non-Room purge step. */
class AndroidConnectionPurgeSideEffects(
    context: Context,
    private val alertRules: AlertRulesRepository,
) : ConnectionPurgeSideEffects {
    private val appContext = context.applicationContext

    override suspend fun clearReminderCache(connectionId: String) {
        MedicationReminderRepository(appContext).clearCachedSchedules(connectionId)
    }

    override suspend fun purgeAlertRules(connectionId: String) {
        alertRules.purge(connectionId)
    }

    override suspend fun clearPushRegistration(connectionId: String) {
        val credentials = CredentialStore(appContext)
        val deviceId = PushDeviceStore(appContext).deviceId()
        credentials.credential(connectionId)?.let { target ->
            val client =
                runCatching {
                    BridgeClients.create(
                        target.baseUrl,
                        target.integrationId,
                        target.apiSecret,
                        allowCleartext = target.allowCleartext,
                    )
                }.getOrNull()
            if (client != null) {
                runCatching { client.unregisterDevice(deviceId) }
                client.close()
            }
        }
        val plan =
            planPushRegistrationAfterPurge(
                credentials = credentials.loadAll(),
                activeId = credentials.activeIntegrationId(),
                purgedId = connectionId,
            )
        if (plan.refreshSurvivorId != null) {
            // The endpoint is shared with a surviving connection; restore that
            // connection's server target instead of clearing the install.
            runCatching {
                refreshSurvivorTarget(plan, credentials::credential) { survivor ->
                    PushRegistration.refreshCapabilities(appContext, survivor)
                }
            }
        } else if (plan.clearInstall) {
            runCatching { PushRegistration.unregister(appContext) }
            PushDeviceStore(appContext).clear()
        }
    }

    override fun cancelReminders(connectionId: String) {
        MedicationReminderScheduler.cancelConnection(appContext, connectionId)
    }

    override fun cancelNotifications(connectionId: String) {
        val manager = NotificationManagerCompat.from(appContext)
        ConnectionNotificationLedger.ids(appContext, connectionId).forEach { manager.cancel(it) }
        ConnectionNotificationLedger.clear(appContext, connectionId)
    }

    override suspend fun clearDeviceCatalog(connectionId: String) {
        io.healthassistant.android.devices
            .DataStoreDeviceCatalogCache(appContext)
            .clear(connectionId)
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
        val sharedWithSurvivors = db.documentDao().referencedIdsOutside(connectionId).toSet()
        DocumentPurge.purge(
            context,
            byteStore,
            documents
                .filterNot { it.id in sharedWithSurvivors }
                .map { DocumentPurge.Target(it.id) },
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

        // Reconcile can drop a document row without dropping its file. Keep only
        // ids still referenced by ANY surviving connection.
        byteStore.retainOnly(db.documentDao().allReferencedIds().toSet())

        timelineCache.clear(connectionId)
        ServerFeatureCache.clear(connectionId)
        sideEffects.clearReminderCache(connectionId)
        sideEffects.purgeAlertRules(connectionId)
        sideEffects.cancelReminders(connectionId)
        sideEffects.cancelNotifications(connectionId)
        sideEffects.clearPushRegistration(connectionId)
        sideEffects.clearDeviceCatalog(connectionId)
    }

    private fun uploadsDir(): File = File(context.applicationContext.filesDir, EncryptedStagedFileStore.DIR_NAME)

    private fun sanitize(id: String): String = id.map { c -> if (c.isLetterOrDigit() || c in "-_") c else '_' }.joinToString("").take(80)
}
