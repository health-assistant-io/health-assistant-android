package io.healthassistant.android.work

import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.OutboxStore
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * C5 follow-up: the sync worker must use the injected SQLCipher-backed outbox
 * and fail closed when it is unavailable — never construct a plaintext store.
 */
class SyncWorkerOutboxTest {
    @Test
    fun `no outbox is resolved when Koin is not started`() {
        assertNull("a missing Koin graph must yield null, not a plaintext fallback", resolveOutbox(null))
    }

    @Test
    fun `the injected outbox is used as-is`() {
        val injected = InMemoryOutboxStore()
        val app = koinApplication { modules(module { single<OutboxStore> { injected } }) }
        try {
            assertSame(injected, resolveOutbox(app.koin))
        } finally {
            app.close()
        }
    }
}
