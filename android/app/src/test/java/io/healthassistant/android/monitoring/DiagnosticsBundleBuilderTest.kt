package io.healthassistant.android.monitoring

import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.source.HcErrorClass
import io.healthassistant.shared.source.HcTypeHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsBundleBuilderTest {
    private val now = 1_700_000_000_000L
    private val environment =
        DiagnosticsEnvironment(
            appVersionName = "1.2.0",
            appVersionCode = 3,
            androidApiLevel = 34,
            buildType = "release",
        )

    private fun monitorWithPhi(): SyncMonitor {
        val source =
            SourceState(
                sourceId = "health_connect",
                displayName = "Jane Doe",
                available = true,
                permissionsGranted = true,
                totalSyncedPerType = mapOf(HcType.WEIGHT to 42),
                lastSyncAt = now - 5_000,
                lastSyncStatus = SyncStatus.Error("Jane Doe MRN 98765 failed"),
                typeHealth =
                    mapOf(
                        HcType.WEIGHT to
                            HcTypeHealth(
                                lastErrorClass = HcErrorClass.AUTH,
                                lastErrorAtMs = now - 1_000,
                                lastSuccessAtMs = now - 2_000,
                                lastSuccessCursorMs = now - 3_000,
                                permissionGranted = true,
                            ),
                        HcType.MENSTRUAL_FLOW to
                            HcTypeHealth(
                                lastErrorClass = HcErrorClass.TRANSIENT,
                                lastErrorAtMs = now - 4_000,
                                permissionGranted = false,
                            ),
                    ),
            )
        return SyncMonitor(
            sources = listOf(source),
            outboxPending = 7,
            outboxDeadLettered = 2,
            deadLetters =
                listOf(
                    DeadLetterSummary(
                        id = "jane-doe-uuid-98765",
                        method = "POST",
                        path = "/examinations/jane-doe-mrn-98765/scan.pdf",
                        attempts = 3,
                        reason = "Server rejected Jane Doe MRN 98765 file scan.pdf",
                    ),
                    DeadLetterSummary(
                        id = "second-id",
                        method = "POST",
                        path = "/sync",
                        attempts = 1,
                        reason = "request timed out",
                    ),
                ),
            progress =
                SyncProgress(
                    active = false,
                    processed = 10,
                    total = 12,
                    perTypeSynced = mapOf(HcType.WEIGHT to 10),
                    perTypeFailed = emptyMap(),
                    startedAt = now - 4_000,
                    lastUpdatedAt = now - 1_000,
                ),
            latestReadings =
                mapOf(
                    HcType.WEIGHT to
                        RawSample(
                            hcType = HcType.WEIGHT,
                            value = 123.4,
                            valueString = "Jane Doe",
                            unit = "kg",
                            timestamp = "2026-12-09T10:00:00Z",
                            performer = "Dr. Jane Doe",
                        ),
                ),
            readingWindow = "Jane Doe 2026",
        )
    }

    @Test
    fun output_contains_only_allowlisted_keys() {
        val output = DiagnosticsBundleBuilder.build(environment, monitorWithPhi(), now)

        assertTrue(output.contains("app.version=1.2.0"))
        assertTrue(output.contains("app.versionCode=3"))
        assertTrue(output.contains("app.buildType=release"))
        assertTrue(output.contains("android.apiLevel=34"))
        assertTrue(output.contains("sync.outbox.pending=7"))
        assertTrue(output.contains("sync.outbox.deadLettered=2"))
        assertTrue(output.contains("deadLetter.reason.other=1"))
        assertTrue(output.contains("deadLetter.reason.timeout=1"))
        assertTrue(output.contains("source.health_connect.syncedTotal=42"))
        assertTrue(output.contains("source.health_connect.lastSyncStatus=error"))
        assertTrue(output.contains("source.health_connect.types.permissionGranted=1"))
        assertTrue(output.contains("source.health_connect.types.permissionDenied=1"))
        assertTrue(output.contains("source.health_connect.errorClass.AUTH=1"))
        assertTrue(output.contains("source.health_connect.errorClass.TRANSIENT=1"))
        assertTrue(output.contains("sync.progress.processed=10"))
    }

    @Test
    fun no_per_type_key_or_type_name_can_reach_the_bundle() {
        val output = DiagnosticsBundleBuilder.build(environment, monitorWithPhi(), now)

        assertFalse("a `type.<name>` key must never be reintroduced", output.contains(".type."))
        assertFalse("the cycle type name must never appear", output.contains("MENSTRUAL"))
        HcType.entries.forEach { type ->
            assertFalse("HC type name leaked into diagnostics: ${type.name}", output.contains(type.name))
        }
    }

    @Test
    fun phi_like_fixture_strings_never_appear_in_the_output() {
        val output = DiagnosticsBundleBuilder.build(environment, monitorWithPhi(), now)

        listOf(
            "Jane Doe",
            "Dr. Jane Doe",
            "98765",
            "jane-doe-uuid",
            "scan.pdf",
            "123.4",
            "2026-12-09T10:00:00Z",
            "Server rejected",
            "request timed out",
        ).forEach { phi ->
            assertFalse("PHI leaked into diagnostics: $phi", output.contains(phi))
        }
    }

    @Test
    fun dead_letter_reasons_reduce_to_fixed_classes() {
        assertEquals("timeout", DiagnosticsBundleBuilder.classifyDeadLetterReason("Connection timed out"))
        assertEquals("auth", DiagnosticsBundleBuilder.classifyDeadLetterReason("HTTP 401 Unauthorized"))
        assertEquals("rate_limited", DiagnosticsBundleBuilder.classifyDeadLetterReason("429 Too Many Requests"))
        assertEquals("server_error", DiagnosticsBundleBuilder.classifyDeadLetterReason("500 Internal Server Error"))
        assertEquals("client_error", DiagnosticsBundleBuilder.classifyDeadLetterReason("422 Unprocessable"))
        assertEquals("network", DiagnosticsBundleBuilder.classifyDeadLetterReason("network unreachable"))
        assertEquals("other", DiagnosticsBundleBuilder.classifyDeadLetterReason("Jane Doe MRN 98765"))
        assertEquals("none", DiagnosticsBundleBuilder.classifyDeadLetterReason(null))
    }
}
