package io.healthassistant.android.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.cache.CachedAllergy
import io.healthassistant.android.data.cache.CachedBiomarker
import io.healthassistant.android.data.cache.CachedClinicalEvent
import io.healthassistant.android.data.cache.CachedDocument
import io.healthassistant.android.data.cache.CachedExamination
import io.healthassistant.android.data.cache.CachedMedication
import io.healthassistant.android.data.cache.CachedNotification
import io.healthassistant.android.data.cache.CachedObservation
import io.healthassistant.android.data.cache.CachedVaccine
import io.healthassistant.android.data.cache.DoseEventEntity
import io.healthassistant.android.data.cache.FileDocumentByteStore
import io.healthassistant.android.data.cache.MedicationSupplyEntity
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.android.data.cache.OutboxEntity
import io.healthassistant.android.data.cache.PlainDocumentFileCodec
import io.healthassistant.shared.data.ServerFeature
import io.healthassistant.shared.data.ServerFeatureCache
import io.healthassistant.shared.data.ServerFeatures
import io.healthassistant.shared.data.SurfaceAvailability
import io.healthassistant.shared.data.TimelineCacheSnapshot
import io.healthassistant.shared.data.TimelineCacheStore
import io.healthassistant.shared.data.cache.CacheDomain
import io.healthassistant.shared.onboarding.ConnectionCredential
import io.healthassistant.shared.sync.OutboxLane
import io.healthassistant.shared.sync.OutboxStatus
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** One connection's purge erases every row and byte it owns, never another's. */
@RunWith(RobolectricTestRunner::class)
class ConnectionPurgeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: ObservationDatabase
    private lateinit var byteStore: FileDocumentByteStore
    private val staged = FakeStagedFileStore()
    private val timeline = FakeTimelineCache()
    private val sideEffects = FakeSideEffects()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ObservationDatabase::class.java).allowMainThreadQueries().build()
        byteStore = FileDocumentByteStore(context, PlainDocumentFileCodec())
        DocumentOpener.purgeViewerCopies(context)
        byteStore.clear()
    }

    @After
    fun tearDown() {
        db.close()
        DocumentOpener.purgeViewerCopies(context)
        byteStore.clear()
        ServerFeatureCache.clear()
    }

    @Test
    fun `an orphaned byte with no row is swept while another connection's bytes remain`() =
        runTest {
            seed("conn-a", "a")
            seed("conn-b", "b")
            byteStore.write("doc-a", "a-bytes".encodeToByteArray())
            byteStore.write("doc-b", "b-bytes".encodeToByteArray())
            byteStore.write("orphan-doc", "orphan-bytes".encodeToByteArray())

            ConnectionPurger(context, db, byteStore, staged, timeline, sideEffects).purge("conn-a")

            assertNull("the rowless byte is gone", byteStore.read("orphan-doc"))
            assertNull("the purged connection's byte is gone", byteStore.read("doc-a"))
            assertEquals("the surviving connection's byte remains", "b-bytes", byteStore.read("doc-b")?.decodeToString())
        }

    @Test
    fun `purging the active connection keeps a survivor's push registration`() {
        val a = ConnectionCredential("http://a", "conn-a")
        val b = ConnectionCredential("http://b", "conn-b")

        val plan = planPushRegistrationAfterPurge(listOf(a, b), activeId = "conn-b", purgedId = "conn-b")

        assertEquals("conn-a", plan.refreshSurvivorId)
        assertFalse(plan.clearInstall)
        assertTrue("only a sole connection clears the install", planPushRegistrationAfterPurge(listOf(b), "conn-b", "conn-b").clearInstall)
    }

    @Test
    fun `a document id shared with a survivor keeps its bytes and viewer copy`() =
        runTest {
            seed("conn-a", "a")
            seed("conn-b", "b")
            db.documentDao().upsertAll(listOf(document("conn-b", "b").copy(id = "doc-a", filename = "shared.pdf")))
            byteStore.write("doc-a", "shared-bytes".encodeToByteArray())
            val viewer = DocumentOpener.cacheBytes(context, "doc-a", ByteArray(1), "shared.pdf")

            ConnectionPurger(context, db, byteStore, staged, timeline, sideEffects).purge("conn-a")

            assertEquals("shared-bytes", byteStore.read("doc-a")?.decodeToString())
            assertTrue("the survivor's viewer copy remains", viewer.exists())
            assertEquals(0, db.documentDao().rowCount("conn-a"))
            assertEquals(2, db.documentDao().rowCount("conn-b"))
        }

    @Test
    fun `the survivor is re-registered with its own integration id`() =
        runTest {
            val a = ConnectionCredential("http://a", "conn-a")
            val b = ConnectionCredential("http://b", "conn-b")
            val plan = planPushRegistrationAfterPurge(listOf(a, b), activeId = "conn-b", purgedId = "conn-b")
            var refreshed: ConnectionCredential? = null

            assertTrue(
                refreshSurvivorTarget(plan, { id -> mapOf(a.integrationId to a)[id] }) {
                    refreshed = it
                },
            )
            assertEquals("conn-a", refreshed?.integrationId)
        }

    @Test
    fun `a 401 leaves every row and staged byte intact`() =
        runTest {
            seed("conn-a", "a")
            byteStore.write("doc-a", "a-bytes".encodeToByteArray())
            val purger = ConnectionPurger(context, db, byteStore, staged, timeline, sideEffects)
            val controller =
                AccessRevocationController(
                    markRevoked = {},
                    purge = { purger.purge(it) },
                    removeCredential = {},
                )

            assertEquals(
                ProbeOutcome.Attention,
                controller.handleProbeFailure("conn-a", code = null, statusCode = 401),
            )
            assertEquals(1, db.cacheDao().rowCount("conn-a"))
            assertTrue("the staged upload survives", "a-ref" in staged.files)
            assertEquals("a-bytes", byteStore.read("doc-a")?.decodeToString())
        }

    @Test
    fun `purge removes all of B while A is untouched`() =
        runTest {
            seed("conn-a", "a")
            seed("conn-b", "b")
            byteStore.write("doc-a", "a-bytes".encodeToByteArray())
            byteStore.write("doc-b", "b-bytes".encodeToByteArray())
            val viewerA = DocumentOpener.cacheBytes(context, "doc-a", ByteArray(1), "scan.pdf")
            val viewerB = DocumentOpener.cacheBytes(context, "doc-b", ByteArray(1), "scan.pdf")
            timeline.saved += "conn-a"
            timeline.saved += "conn-b"

            ConnectionPurger(context, db, byteStore, staged, timeline, sideEffects).purge("conn-b")

            assertEquals(1, db.cacheDao().rowCount("conn-a"))
            assertEquals(0, db.cacheDao().rowCount("conn-b"))
            assertEquals(1, db.biomarkerDao().rowCount("conn-a"))
            assertEquals(0, db.biomarkerDao().rowCount("conn-b"))
            assertEquals(1, db.examinationDao().rowCount("conn-a"))
            assertEquals(0, db.examinationDao().rowCount("conn-b"))
            assertEquals(1, db.documentDao().rowCount("conn-a"))
            assertEquals(0, db.documentDao().rowCount("conn-b"))
            assertEquals(1, db.clinicalRecordDao().medicationCount("conn-a"))
            assertEquals(0, db.clinicalRecordDao().medicationCount("conn-b"))
            assertEquals(1, db.clinicalRecordDao().allergyCount("conn-a"))
            assertEquals(0, db.clinicalRecordDao().allergyCount("conn-b"))
            assertEquals(1, db.clinicalRecordDao().vaccineCount("conn-a"))
            assertEquals(0, db.clinicalRecordDao().vaccineCount("conn-b"))
            assertEquals(1, db.clinicalRecordDao().clinicalEventCount("conn-a"))
            assertEquals(0, db.clinicalRecordDao().clinicalEventCount("conn-b"))
            assertEquals(1, db.notificationDao().rowCount("conn-a"))
            assertEquals(0, db.notificationDao().rowCount("conn-b"))
            assertEquals(1, db.doseEventDao().count("conn-a"))
            assertEquals(0, db.doseEventDao().count("conn-b"))
            assertNotNull(db.supplyDao().get("conn-a", "med-a"))
            assertNull(db.supplyDao().get("conn-b", "med-b"))
            assertNotNull(db.cacheMetaDao().get("conn-a", CacheDomain.OBSERVATIONS.wire))
            assertNull(db.cacheMetaDao().get("conn-b", CacheDomain.OBSERVATIONS.wire))

            assertEquals(1, db.outboxDao().forConnection("conn-a").size)
            assertTrue(db.outboxDao().forConnection("conn-b").isEmpty())

            assertTrue("B's staged upload bytes are gone", "b-ref" !in staged.files)
            assertTrue("A's staged upload bytes survive", "a-ref" in staged.files)
            assertNull("B's ha_docs bytes are gone", byteStore.read("doc-b"))
            assertEquals("A's ha_docs bytes survive", "a-bytes", byteStore.read("doc-a")?.decodeToString())
            assertFalse("B's viewer copy is gone", viewerB.exists())
            assertTrue("A's viewer copy survives", viewerA.exists())
            assertTrue("B's timeline snapshot is gone", "conn-b" !in timeline.saved)
            assertTrue("A's timeline snapshot survives", "conn-a" in timeline.saved)
            assertEquals("conn-b", sideEffects.reminderClearedFor)
            assertEquals("conn-b", sideEffects.alertRulesPurgedFor)
            assertEquals("conn-b", sideEffects.remindersCancelledFor)
            assertEquals("conn-b", sideEffects.notificationsCancelledFor)
            assertEquals("conn-b", sideEffects.pushClearedFor)
            assertEquals("conn-b", sideEffects.catalogClearedFor)
        }

    @Test
    fun `a purge forgets the connection's handshake and leaves a survivor's`() =
        runTest {
            ServerFeatureCache.put("http://a", "conn-a", ServerFeatures.fromEnvelope(emptyList()))
            ServerFeatureCache.put("http://b", "conn-b", ServerFeatures.fromEnvelope(emptyList()))

            ConnectionPurger(context, db, byteStore, staged, timeline, sideEffects).purge("conn-b")

            assertEquals(
                "a purged connection's handshake cannot hide a re-onboarded surface",
                SurfaceAvailability.UNKNOWN,
                ServerFeatureCache.get("http://b", "conn-b").availability(ServerFeature.TIMELINE),
            )
            assertEquals(
                SurfaceAvailability.DISABLED,
                ServerFeatureCache.get("http://a", "conn-a").availability(ServerFeature.TIMELINE),
            )
        }

    private suspend fun seed(
        connectionId: String,
        suffix: String,
    ) {
        db.cacheDao().upsertAll(listOf(observation(connectionId, suffix)))
        db.biomarkerDao().upsertAll(listOf(biomarker(connectionId, suffix)))
        db.examinationDao().upsertAll(listOf(examination(connectionId, suffix)))
        db.documentDao().upsertAll(listOf(document(connectionId, suffix)))
        db.clinicalRecordDao().upsertMedications(listOf(medication(connectionId, suffix)))
        db.clinicalRecordDao().upsertAllergies(listOf(allergy(connectionId, suffix)))
        db.clinicalRecordDao().upsertVaccines(listOf(vaccine(connectionId, suffix)))
        db.clinicalRecordDao().upsertClinicalEvents(listOf(clinicalEvent(connectionId, suffix)))
        db.notificationDao().upsertAll(listOf(notification(connectionId, suffix)))
        db.cacheMetaDao().recordSuccess(connectionId, CacheDomain.OBSERVATIONS.wire, 1L, 1)
        db.doseEventDao().upsert(dose(connectionId, suffix))
        db.supplyDao().upsert(
            MedicationSupplyEntity(
                connectionId = connectionId,
                medicationId = "med-$suffix",
                supplyCount = 10,
                lowThreshold = 2,
                countedAtMs = 1L,
                notifiedAtMs = null,
            ),
        )
        db.outboxDao().upsert(
            OutboxEntity(
                id = "outbox-$suffix",
                method = "POST",
                path = "/documents",
                payload = ByteArray(0),
                lane = OutboxLane.LARGE,
                contentRef = "$suffix-ref",
                status = OutboxStatus.PENDING,
                attempts = 0,
                nextAttemptAt = 0,
                createdAt = 1L,
                deadReason = null,
                connectionId = connectionId,
            ),
        )
        staged.files["$suffix-ref"] = "$suffix-staged".encodeToByteArray()
    }

    private fun observation(
        c: String,
        s: String,
    ) = CachedObservation(
        connectionId = c,
        biomarkerCode = "8867-4",
        id = "obs-$s",
        effectiveDatetime = null,
        effectiveEpochMs = 1L,
        rawValue = 1.0,
        normalizedValue = null,
        normalizedUnit = null,
        valueString = null,
        codeText = null,
        codingDisplay = null,
        codingSystem = null,
        referenceRangeLow = null,
        referenceRangeHigh = null,
        biomarkerId = null,
        biomarkerSlug = null,
        biomarkerValueType = null,
        interpretation = null,
        relativeScore = null,
        biomarkerReferenceRangeMin = null,
        biomarkerReferenceRangeMax = null,
    )

    private fun biomarker(
        c: String,
        s: String,
    ) = CachedBiomarker(
        connectionId = c,
        id = "bio-$s",
        name = "Heart rate",
        slug = null,
        code = "8867-4",
        codingSystem = null,
        unit = "bpm",
        isTelemetry = true,
        referenceRangeMin = null,
        referenceRangeMax = null,
        valueType = null,
        info = null,
    )

    private fun examination(
        c: String,
        s: String,
    ) = CachedExamination(
        connectionId = c,
        id = "exam-$s",
        examinationDate = "2026-01-01",
        notes = null,
        patientNotes = null,
        extractionStatus = null,
        diagnoses = null,
        impressions = null,
        category = null,
        labName = null,
        externalId = null,
    )

    private fun document(
        c: String,
        s: String,
    ) = CachedDocument(
        connectionId = c,
        id = "doc-$s",
        filename = "$s.pdf",
        status = null,
        progress = null,
        externalId = null,
        createdAt = null,
        contentType = "application/pdf",
        fileSize = 1L,
        examinationId = null,
        localPath = null,
        localCachedAt = null,
    )

    private fun medication(
        c: String,
        s: String,
    ) = CachedMedication(
        connectionId = c,
        id = "med-$s",
        status = null,
        intent = null,
        codeJson = null,
        startDate = null,
        endDate = null,
        dosage = null,
        frequencyJson = null,
        reason = null,
        note = null,
        examinationId = null,
        createdAt = null,
        updatedAt = null,
    )

    private fun allergy(
        c: String,
        s: String,
    ) = CachedAllergy(
        connectionId = c,
        id = "allergy-$s",
        clinicalStatus = null,
        verificationStatus = null,
        category = null,
        criticality = null,
        codeJson = null,
        onsetDate = null,
        resolvedDate = null,
        lastOccurrence = null,
        note = null,
        reactionsJson = null,
        createdAt = null,
        updatedAt = null,
    )

    private fun vaccine(
        c: String,
        s: String,
    ) = CachedVaccine(
        connectionId = c,
        id = "vaccine-$s",
        status = null,
        vaccineCodeJson = null,
        administeredAt = null,
        doseNumber = null,
        lotNumber = null,
        manufacturer = null,
        location = null,
        note = null,
        examinationId = null,
        createdAt = null,
        updatedAt = null,
    )

    private fun clinicalEvent(
        c: String,
        s: String,
    ) = CachedClinicalEvent(
        connectionId = c,
        id = "event-$s",
        patientId = null,
        typeId = null,
        typeName = null,
        typeSlug = null,
        typeIcon = null,
        typeColor = null,
        status = null,
        title = null,
        description = null,
        onsetDate = null,
        resolvedDate = null,
        codingSystem = null,
        code = null,
        createdAt = null,
        updatedAt = null,
    )

    private fun notification(
        c: String,
        s: String,
    ) = CachedNotification(
        connectionId = c,
        recipientId = "recipient-$s",
        status = null,
        readAt = null,
        dismissedAt = null,
        notificationId = null,
        title = null,
        body = null,
        type = null,
        category = null,
        severity = null,
        source = null,
        payloadJson = null,
        patientId = null,
        createdAt = null,
    )

    private fun dose(
        c: String,
        s: String,
    ) = DoseEventEntity(
        connectionId = c,
        clientUuid = "dose-$s",
        medicationId = "med-$s",
        scheduledAtMs = 1L,
        scheduledLocalKey = null,
        scheduledZoneId = null,
        status = "PENDING",
        takenAtMs = null,
        skippedAtMs = null,
        snoozedUntilMs = null,
        actor = null,
        source = "device",
        note = null,
        syncState = "PENDING",
        deadReason = null,
        createdAtMs = 1L,
        updatedAtMs = 1L,
    )

    private class FakeStagedFileStore : StagedFileStore {
        val files = mutableMapOf<String, ByteArray>()

        override fun write(
            id: String,
            bytes: ByteArray,
        ): String {
            val ref = "$id-ref"
            files[ref] = bytes
            return ref
        }

        override fun read(contentRef: String): ByteArray? = files[contentRef]

        override fun delete(contentRef: String) {
            files.remove(contentRef)
        }
    }

    private class FakeSideEffects : ConnectionPurgeSideEffects {
        var reminderClearedFor: String? = null
        var alertRulesPurgedFor: String? = null
        var pushClearedFor: String? = null
        var remindersCancelledFor: String? = null
        var notificationsCancelledFor: String? = null
        var catalogClearedFor: String? = null

        override suspend fun clearReminderCache(connectionId: String) {
            reminderClearedFor = connectionId
        }

        override suspend fun purgeAlertRules(connectionId: String) {
            alertRulesPurgedFor = connectionId
        }

        override suspend fun clearPushRegistration(connectionId: String) {
            pushClearedFor = connectionId
        }

        override fun cancelReminders(connectionId: String) {
            remindersCancelledFor = connectionId
        }

        override fun cancelNotifications(connectionId: String) {
            notificationsCancelledFor = connectionId
        }

        override suspend fun clearDeviceCatalog(connectionId: String) {
            catalogClearedFor = connectionId
        }
    }

    private class FakeTimelineCache : TimelineCacheStore {
        val saved = mutableSetOf<String>()

        override suspend fun load(connectionId: String): TimelineCacheSnapshot? = null

        override suspend fun save(
            connectionId: String,
            snapshot: TimelineCacheSnapshot,
        ) {
            saved += connectionId
        }

        override suspend fun clear(connectionId: String) {
            saved -= connectionId
        }
    }
}
