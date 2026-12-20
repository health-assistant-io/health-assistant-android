package io.healthassistant.android.source

import io.healthassistant.shared.healthconnect.HcType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HcContributorScanTest {
    @Test
    fun `activity is grouped by origin newest first with distinct ordered types`() {
        val origins =
            groupContributorActivity(
                listOf(
                    HcContributorActivity("com.sec.android.app.shealth", HcType.STEPS, 1_000L),
                    HcContributorActivity("com.sec.android.app.shealth", HcType.HEART_RATE, 2_000L),
                    HcContributorActivity("com.sec.android.app.shealth", HcType.STEPS, 3_000L),
                    HcContributorActivity("com.ouraring.oura", HcType.SLEEP_DURATION, 5_000L),
                ),
            )
        assertEquals(listOf("com.ouraring.oura", "com.sec.android.app.shealth"), origins.map { it.packageName })
        val samsung = origins.last()
        assertEquals(listOf(HcType.HEART_RATE, HcType.STEPS), samsung.types)
        assertEquals(3_000L, samsung.lastSeenMs)
        assertEquals(listOf(HcType.SLEEP_DURATION), origins.first().types)
        assertEquals(5_000L, origins.first().lastSeenMs)
    }

    @Test
    fun `all declared health connect record types are scanned and the window is 30 days`() {
        assertEquals(HcType.entries.toList(), CONTRIBUTOR_RECORD_TYPES)
        assertEquals(36, CONTRIBUTOR_RECORD_TYPES.size)
        assertEquals(30L, CONTRIBUTOR_WINDOW_DAYS)
        assertEquals(50, CONTRIBUTOR_PAGE_SIZE)
    }

    @Test
    fun `scan fetches one page for allowed types only and skips blank origins`() =
        runTest {
            val requested = mutableListOf<HcType>()
            val origins =
                scanContributorTypes(setOf(HcType.HEART_RATE, HcType.STEPS)) { type ->
                    requested += type
                    when (type) {
                        HcType.HEART_RATE ->
                            listOf(
                                HcContributorRecord("com.acme.watch", 2_000L),
                                HcContributorRecord("", 4_000L),
                                HcContributorRecord(null, 4_000L),
                                HcContributorRecord("com.acme.watch", null),
                            )
                        HcType.STEPS -> listOf(HcContributorRecord("com.acme.watch", 1_000L))
                        else -> emptyList()
                    }
                }
            assertEquals(listOf(HcType.HEART_RATE, HcType.STEPS), requested)
            assertEquals(1, origins.size)
            assertEquals("com.acme.watch", origins.single().packageName)
            assertEquals(listOf(HcType.HEART_RATE, HcType.STEPS), origins.single().types)
            assertEquals(2_000L, origins.single().lastSeenMs)
        }

    @Test
    fun `a throwing type is skipped while the remaining types still report`() =
        runTest {
            val origins =
                scanContributorTypes(setOf(HcType.HEART_RATE, HcType.STEPS, HcType.WEIGHT)) { type ->
                    when (type) {
                        HcType.STEPS -> throw SecurityException("denied")
                        HcType.WEIGHT -> listOf(HcContributorRecord("com.acme.scale", 7_000L))
                        else -> listOf(HcContributorRecord("com.acme.watch", 3_000L))
                    }
                }
            assertEquals(setOf("com.acme.watch", "com.acme.scale"), origins.map { it.packageName }.toSet())
            assertEquals(listOf(HcType.HEART_RATE), origins.first { it.packageName == "com.acme.watch" }.types)
            assertEquals(listOf(HcType.WEIGHT), origins.first { it.packageName == "com.acme.scale" }.types)
        }

    @Test
    fun `last seen is the newest record end time and per-type requests are once`() =
        runTest {
            var calls = 0
            val origins =
                scanContributorTypes(setOf(HcType.HEART_RATE)) { _ ->
                    calls += 1
                    listOf(
                        HcContributorRecord("com.acme.watch", 10_000L),
                        HcContributorRecord("com.acme.watch", 25_500L),
                        HcContributorRecord("com.acme.watch", 12_000L),
                    )
                }
            assertEquals(1, calls)
            assertEquals(25_500L, origins.single().lastSeenMs)
            assertEquals(listOf(HcType.HEART_RATE), origins.single().types)
            assertTrue(origins.single().types.isNotEmpty())
        }
}
