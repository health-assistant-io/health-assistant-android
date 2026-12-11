package io.healthassistant.android.data.cache

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Migration gate for v8 → v9 (offline-first M9, plan §6): the rebuild that
 * scopes every cache table by `connection_id` must preserve every pre-migration
 * row, backfill the id of the ACTIVE connection, keep PK dedupe semantics, and
 * create the `cache_meta` staleness table — against the real SQLite, validated
 * by `MigrationTestHelper` against the exported v8/v9 schemas (no
 * hand-rolled DDL trust). `fallbackToDestructiveMigration` stays off; a failed
 * migration must never wipe health data.
 */
@RunWith(RobolectricTestRunner::class)
class CacheMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), ObservationDatabase::class.java)

    @Test
    fun migrate_8_to_9_backfills_the_active_connection_and_preserves_rows() =
        runTest {
            val db = helper.createDatabase(DB_NAME, 8)
            db.execSQL(
                """
                INSERT INTO observation_cache (
                    id, biomarker_code, effective_datetime, effective_epoch_ms, raw_value,
                    normalized_value, normalized_unit, value_string, code_text, coding_display,
                    coding_system, reference_range_low, reference_range_high, biomarker_id,
                    biomarker_slug, biomarker_value_type, interpretation, relative_score,
                    biomarker_reference_range_min, biomarker_reference_range_max
                ) VALUES ('o1', '8867-4', '2026-08-14T08:00:00Z', 1755164800000, 70.0,
                          70.0, 'bpm', NULL, 'Heart rate', 'Heart rate', 'http://loinc.org',
                          NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO biomarker_cache (
                    id, name, slug, code, coding_system, unit, is_telemetry,
                    reference_range_min, reference_range_max, value_type, info
                ) VALUES ('b1', 'Heart rate', 'heart-rate', '8867-4', 'http://loinc.org', 'bpm', 1, 60.0, 100.0, 'numeric', NULL)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO examination_cache (
                    id, examination_date, notes, patient_notes, extraction_status,
                    diagnoses, impressions, category, lab_name, external_id
                ) VALUES ('e1', '2026-08-01', 'note', NULL, 'processed', NULL, NULL, NULL, NULL, NULL)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO document_cache (
                    id, filename, status, progress, external_id, created_at, content_type,
                    file_size, examination_id, local_path, local_cached_at
                ) VALUES ('d1', 'lab.pdf', 'processed', NULL, NULL, '2026-08-01T00:00:00Z', 'application/pdf', 10, 'e1', NULL, NULL)
                """.trimIndent(),
            )
            db.execSQL(
                "INSERT INTO medication_cache (id, status, intent, codeJson, startDate, endDate, dosage, frequencyJson, reason, note, examinationId, createdAt, updatedAt) VALUES ('m1', 'ACTIVE', 'PLAN', NULL, '2026-01-01', NULL, '1 pill', NULL, NULL, NULL, NULL, NULL, NULL)",
            )
            db.execSQL(
                "INSERT INTO allergy_cache (id, clinicalStatus, verificationStatus, category, criticality, codeJson, onsetDate, resolvedDate, lastOccurrence, note, reactionsJson, createdAt, updatedAt) VALUES ('a1', 'ACTIVE', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL)",
            )
            db.execSQL(
                "INSERT INTO vaccine_cache (id, status, vaccineCodeJson, administeredAt, doseNumber, lotNumber, manufacturer, location, note, examinationId, createdAt, updatedAt) VALUES ('v1', 'COMPLETED', NULL, '2025-01-01', '1', NULL, NULL, NULL, NULL, NULL, NULL, NULL)",
            )
            db.execSQL(
                "INSERT INTO clinical_event_cache (id, patientId, typeId, typeName, typeSlug, typeIcon, typeColor, status, title, description, onsetDate, resolvedDate, codingSystem, code, createdAt, updatedAt) VALUES ('c1', NULL, NULL, NULL, NULL, NULL, NULL, 'ACTIVE', 'Flu', NULL, '2026-02-01', NULL, NULL, NULL, NULL, NULL)",
            )
            db.execSQL(
                "INSERT INTO notification_cache (recipientId, status, readAt, dismissedAt, notificationId, title, body, type, category, severity, source, payloadJson, patientId, createdAt) VALUES ('r1', 'unread', NULL, NULL, 'n1', 'Hi', NULL, NULL, NULL, NULL, NULL, NULL, NULL, '2026-08-01T00:00:00Z')",
            )
            db.close()

            helper.runMigrationsAndValidate(DB_NAME, 9, true, CacheMigrations.migration8to9(ACTIVE))

            val context = ApplicationProvider.getApplicationContext<Context>()
            val room =
                Room
                    .databaseBuilder(context, ObservationDatabase::class.java, DB_NAME)
                    .allowMainThreadQueries()
                    .addMigrations(
                        CacheMigrations.MIGRATION_9_10,
                        CacheMigrations.MIGRATION_10_11,
                        CacheMigrations.MIGRATION_11_12,
                        CacheMigrations.MIGRATION_12_13,
                    ).build()
            try {
                assertEquals(1, room.cacheDao().rowCount(ACTIVE))
                assertEquals(
                    "8867-4",
                    room
                        .cacheDao()
                        .latestForCode(ACTIVE, "8867-4")
                        .first()
                        ?.biomarkerCode,
                )
                assertEquals(1, room.biomarkerDao().rowCount(ACTIVE))
                assertEquals(1, room.examinationDao().rowCount(ACTIVE))
                assertEquals(1, room.documentDao().rowCount(ACTIVE))
                assertEquals(1, room.clinicalRecordDao().medicationCount(ACTIVE))
                assertEquals(1, room.clinicalRecordDao().allergyCount(ACTIVE))
                assertEquals(1, room.clinicalRecordDao().vaccineCount(ACTIVE))
                assertEquals(1, room.clinicalRecordDao().clinicalEventCount(ACTIVE))
                assertEquals(1, room.notificationDao().rowCount(ACTIVE))
                assertEquals("no other connection may own the backfilled rows", 0, room.cacheDao().rowCount("someone-else"))

                room.cacheMetaDao().recordSuccess(ACTIVE, "observations", 42L, 1)
                val meta = room.cacheMetaDao().get(ACTIVE, "observations")
                assertEquals("cache_meta must exist with the plan's shape", 42L, meta?.lastSuccessAtEpochMs)
            } finally {
                room.close()
            }
        }

    @Test
    fun migrate_9_to_10_adds_the_dose_event_table() =
        runTest {
            val db = helper.createDatabase(DB_NAME_10, 9)
            db.close()

            helper.runMigrationsAndValidate(DB_NAME_10, 10, true, CacheMigrations.MIGRATION_9_10)

            val context = ApplicationProvider.getApplicationContext<Context>()
            val room =
                Room
                    .databaseBuilder(context, ObservationDatabase::class.java, DB_NAME_10)
                    .allowMainThreadQueries()
                    .addMigrations(
                        CacheMigrations.MIGRATION_10_11,
                        CacheMigrations.MIGRATION_11_12,
                        CacheMigrations.MIGRATION_12_13,
                    ).build()
            try {
                room.doseEventDao().upsert(
                    DoseEventEntity(
                        connectionId = ACTIVE,
                        clientUuid = "client-1",
                        medicationId = "med-1",
                        scheduledAtMs = 1_000L,
                        scheduledLocalKey = null,
                        scheduledZoneId = null,
                        status = "taken",
                        takenAtMs = 1_000L,
                        skippedAtMs = null,
                        snoozedUntilMs = null,
                        actor = null,
                        source = "app",
                        note = null,
                        syncState = "PENDING",
                        deadReason = null,
                        createdAtMs = 1_000L,
                        updatedAtMs = 1_000L,
                    ),
                )
                assertEquals(1, room.doseEventDao().count(ACTIVE))
                assertEquals("client-1", room.doseEventDao().get(ACTIVE, "client-1")?.clientUuid)
            } finally {
                room.close()
            }
        }

    @Test
    fun migrate_10_to_11_adds_the_device_local_supply_table() =
        runTest {
            val db = helper.createDatabase(DB_NAME_11, 10)
            db.close()

            helper.runMigrationsAndValidate(DB_NAME_11, 11, true, CacheMigrations.MIGRATION_10_11)

            val context = ApplicationProvider.getApplicationContext<Context>()
            val room =
                Room
                    .databaseBuilder(context, ObservationDatabase::class.java, DB_NAME_11)
                    .allowMainThreadQueries()
                    .addMigrations(CacheMigrations.MIGRATION_11_12, CacheMigrations.MIGRATION_12_13)
                    .build()
            try {
                room.supplyDao().upsert(
                    MedicationSupplyEntity(
                        connectionId = ACTIVE,
                        medicationId = "med-1",
                        supplyCount = 20,
                        lowThreshold = 5,
                        countedAtMs = 1_000L,
                        notifiedAtMs = null,
                    ),
                )
                val stored = room.supplyDao().get(ACTIVE, "med-1")!!
                assertEquals(20, stored.supplyCount)
                assertEquals(5, stored.lowThreshold)
                assertEquals("supply is connection scoped", null, room.supplyDao().get("someone-else", "med-1"))
            } finally {
                room.close()
            }
        }

    @Test
    fun migrate_11_to_12_adds_the_dose_occurrence_identity() =
        runTest {
            val db = helper.createDatabase(DB_NAME_12, 11)
            db.close()

            helper.runMigrationsAndValidate(DB_NAME_12, 12, true, CacheMigrations.MIGRATION_11_12)

            val context = ApplicationProvider.getApplicationContext<Context>()
            val room =
                Room
                    .databaseBuilder(context, ObservationDatabase::class.java, DB_NAME_12)
                    .allowMainThreadQueries()
                    .addMigrations(CacheMigrations.MIGRATION_12_13)
                    .build()
            try {
                room.doseEventDao().upsert(
                    DoseEventEntity(
                        connectionId = ACTIVE,
                        clientUuid = "client-1",
                        medicationId = "med-1",
                        scheduledAtMs = 1_000L,
                        scheduledLocalKey = "2026-12-10 09:00",
                        scheduledZoneId = "Europe/Athens",
                        status = "taken",
                        takenAtMs = 1_000L,
                        skippedAtMs = null,
                        snoozedUntilMs = null,
                        actor = null,
                        source = "app",
                        note = null,
                        syncState = "PENDING",
                        deadReason = null,
                        createdAtMs = 1_000L,
                        updatedAtMs = 1_000L,
                    ),
                )
                val stored = room.doseEventDao().get(ACTIVE, "client-1")!!
                assertEquals("2026-12-10 09:00", stored.scheduledLocalKey)
                assertEquals("Europe/Athens", stored.scheduledZoneId)
            } finally {
                room.close()
            }
        }

    @Test
    fun migrate_12_to_13_adds_the_outbox_connection_id() =
        runTest {
            val db = helper.createDatabase(DB_NAME_13, 12)
            db.execSQL(
                """
                INSERT INTO outbox (
                    id, method, path, payload, lane, content_ref, status, attempts,
                    next_attempt_at, created_at, dead_reason
                ) VALUES (
                    'legacy', 'POST', '/sync', X'7b7d', 'DEFAULT', NULL, 'PENDING', 0, 0, 1, NULL
                )
                """.trimIndent(),
            )
            db.close()

            helper.runMigrationsAndValidate(DB_NAME_13, 13, true, CacheMigrations.MIGRATION_12_13)

            val context = ApplicationProvider.getApplicationContext<Context>()
            val room =
                Room
                    .databaseBuilder(context, ObservationDatabase::class.java, DB_NAME_13)
                    .allowMainThreadQueries()
                    .addMigrations(CacheMigrations.MIGRATION_12_13)
                    .build()
            try {
                assertNull("pre-W3 rows stay unassigned", room.outboxDao().get("legacy")?.connectionId)
            } finally {
                room.close()
            }
        }

    @Test
    fun migrate_12_to_13_stamps_legacy_rows_when_one_connection_exists() =
        runTest {
            val db = helper.createDatabase(DB_NAME_13_SOLE, 12)
            db.execSQL(
                """
                INSERT INTO outbox (
                    id, method, path, payload, lane, content_ref, status, attempts,
                    next_attempt_at, created_at, dead_reason
                ) VALUES (
                    'legacy', 'POST', '/sync', X'7b7d', 'DEFAULT', NULL, 'PENDING', 0, 0, 1, NULL
                )
                """.trimIndent(),
            )
            db.close()

            helper.runMigrationsAndValidate(
                DB_NAME_13_SOLE,
                13,
                true,
                CacheMigrations.migration12to13("conn-only"),
            )

            val context = ApplicationProvider.getApplicationContext<Context>()
            val room =
                Room
                    .databaseBuilder(context, ObservationDatabase::class.java, DB_NAME_13_SOLE)
                    .allowMainThreadQueries()
                    .addMigrations(CacheMigrations.migration12to13("conn-only"))
                    .build()
            try {
                assertEquals("conn-only", room.outboxDao().get("legacy")?.connectionId)
            } finally {
                room.close()
            }
        }

    private companion object {
        const val DB_NAME = "migration-test.db"
        const val DB_NAME_10 = "migration-dose-test.db"
        const val DB_NAME_11 = "migration-supply-test.db"
        const val DB_NAME_12 = "migration-dose-identity-test.db"
        const val DB_NAME_13 = "migration-outbox-connection-test.db"
        const val DB_NAME_13_SOLE = "migration-outbox-connection-sole-test.db"
        const val ACTIVE = "active-integration"
    }
}
