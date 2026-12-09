package io.healthassistant.shared.source

import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.sync.HealthSyncPipeline
import io.healthassistant.shared.sync.InMemoryOutboxStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BUG-012 regression: [ManualEntrySource] no longer holds an in-memory queue —
 * a manual reading must go through the durable outbox instead, so this source
 * drains nothing and can never lose a reading on restart.
 */
class ManualEntrySourceTest {
    @Test
    fun is_always_available_and_advertises_all_types() =
        runBlocking {
            val source = ManualEntrySource()
            assertTrue(source.isAvailable())
            assertEquals(HcType.entries, source.availableTypes)
            assertEquals("manual", source.id)
        }

    @Test
    fun the_source_never_holds_readings_of_its_own() =
        runBlocking {
            val source = ManualEntrySource()
            val outbox = InMemoryOutboxStore()

            val result = HealthSyncPipeline(outbox).readAndEnqueue(source, source.availableTypes.toSet(), emptyMap())

            assertEquals(0, result.enqueued)
            assertTrue(outbox.snapshot().isEmpty())
            assertTrue(source.read(setOf(HcType.HEART_RATE), emptyMap()).samples.isEmpty())
        }
}
