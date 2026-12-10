package io.healthassistant.shared.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** W1.0a contract: `/sync` counters decode into a count-only outcome; an old
 *  core's shape (no fields) is tolerated and one pass merges batch counters. */
class SyncOutcomeTest {

    @Test
    fun `decodes the three outcome buckets and never carries a name or value`() {
        val outcome =
            SyncOutcome.parse(
                """
                {"success":true,"metrics_synced":3,
                 "rejected":[{"code":"8867-4","count":2}],
                 "mapping_gaps":[{"code":"ha-exam","count":1}],
                 "possible_duplicates":[{"code":null,"count":4}]}
                """.trimIndent(),
            )!!
        assertEquals(2, outcome.rejectedCount)
        assertEquals(1, outcome.mappingGapCount)
        assertEquals(4, outcome.duplicateCount)
        assertEquals(2, outcome.rejectedFor("8867-4"))
        assertEquals(1, outcome.mappingGapFor("ha-exam"))
        assertEquals(0, outcome.mappingGapFor("8867-4"))
        assertEquals(4, outcome.duplicatesFor(null))
    }

    @Test
    fun `an old core without outcome fields decodes to an empty outcome`() {
        val outcome = SyncOutcome.parse("""{"success":true,"metrics_synced":1}""")!!
        assertTrue(outcome.isEmpty)
        assertEquals(0, outcome.duplicateCount)
    }

    @Test
    fun `a non-sync body is rejected instead of crashing the sender`() {
        assertNull(SyncOutcome.parse("not json"))
    }

    @Test
    fun `one drain pass merges counters across batches`() {
        val first = SyncOutcome.parse("""{"success":true,"possible_duplicates":[{"code":"2339-0","count":2}]}""")!!
        val second = SyncOutcome.parse("""{"success":true,"possible_duplicates":[{"code":"2339-0","count":3}]}""")!!
        val merged = first.plus(second)
        assertEquals(5, merged.duplicateCount)
        assertEquals(5, merged.duplicatesFor("2339-0"))
    }
}
