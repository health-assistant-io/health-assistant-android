package io.healthassistant.android.source

import io.healthassistant.shared.healthconnect.HcType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun `supported scan subset is bounded and contains common device record types`() {
        assertNull(CONTRIBUTOR_RECORD_TYPES.firstOrNull { it == HcType.MENSTRUAL_FLOW })
        assertEquals(HcType.HEART_RATE, CONTRIBUTOR_RECORD_TYPES.first())
        assertEquals(16, CONTRIBUTOR_RECORD_TYPES.size)
        assertEquals(30L, CONTRIBUTOR_WINDOW_DAYS)
    }
}
