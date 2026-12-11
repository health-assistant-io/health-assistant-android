package io.healthassistant.shared.data.upload

import io.healthassistant.shared.sync.DeadLetterPreview
import io.healthassistant.shared.sync.LargeDocumentBody
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxLane
import io.healthassistant.shared.sync.OutboxStatus
import io.healthassistant.shared.sync.OutboxStore
import io.healthassistant.shared.sync.PendingPreview
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncCoordinator
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.test.runTest
import java.io.File
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * An offline upload survives the store being closed and reopened: the staged
 * LARGE row is sent exactly once, and a later drain cannot duplicate it. The
 * store is file-backed, so the second coordinator sees only what a fresh
 * process would see.
 */
class OfflineDocumentDrainTest {
    private class FakeStaging : UploadStaging {
        val files = LinkedHashMap<String, ByteArray>()

        override fun write(
            id: String,
            bytes: ByteArray,
        ): String = "stage://$id".also { files[it] = bytes.copyOf() }

        override fun delete(contentRef: String) {
            files.remove(contentRef)
        }
    }

    /** Minimal durable store: every mutation is written to one text file. */
    private class PersistedStore(
        private val file: File,
    ) : OutboxStore {
        private val items = LinkedHashMap<String, OutboxItem>()

        init {
            if (file.isFile) {
                file.readLines().filter { it.isNotBlank() }.forEach { line ->
                    val f = line.split('\t')
                    items[f[0]] =
                        OutboxItem(
                            id = f[0],
                            method = f[1],
                            path = f[2],
                            payload = Base64.getDecoder().decode(f[3]),
                            lane = OutboxLane.valueOf(f[4]),
                            contentRef = f[5].takeIf { it != "-" },
                            status = OutboxStatus.valueOf(f[6]),
                            attempts = f[7].toInt(),
                            nextAttemptAt = f[8].toLong(),
                            createdAt = f[9].toLong(),
                            deadReason = f[10].takeIf { it != "-" },
                            connectionId = f[11].takeIf { it != "-" },
                        )
                }
            }
        }

        private fun save() {
            file.writeText(
                items.values.joinToString("\n") { i ->
                    listOf(
                        i.id,
                        i.method,
                        i.path,
                        Base64.getEncoder().encodeToString(i.payload),
                        i.lane.name,
                        i.contentRef ?: "-",
                        i.status.name,
                        i.attempts.toString(),
                        i.nextAttemptAt.toString(),
                        i.createdAt.toString(),
                        i.deadReason ?: "-",
                        i.connectionId ?: "-",
                    ).joinToString("\t")
                },
            )
        }

        override suspend fun enqueue(item: OutboxItem) {
            items[item.id] = item
            save()
        }

        override suspend fun get(id: String): OutboxItem? = items[id]

        override suspend fun claim(
            lane: OutboxLane,
            limit: Int,
            now: Long,
        ): List<OutboxItem> {
            val claimed =
                items.values
                    .filter { it.lane == lane && it.status == OutboxStatus.PENDING && it.nextAttemptAt <= now }
                    .sortedBy { it.createdAt }
                    .take(limit)
                    .map {
                        it.copy(
                            status = OutboxStatus.IN_FLIGHT,
                            nextAttemptAt = now + OutboxStore.IN_FLIGHT_LEASE_MS,
                        )
                    }
            claimed.forEach { items[it.id] = it }
            if (claimed.isNotEmpty()) save()
            return claimed
        }

        override suspend fun reclaimInFlight(now: Long): Int {
            val stranded = items.values.filter { it.status == OutboxStatus.IN_FLIGHT && it.nextAttemptAt <= now }
            stranded.forEach { items[it.id] = it.copy(status = OutboxStatus.PENDING, nextAttemptAt = 0L) }
            if (stranded.isNotEmpty()) save()
            return stranded.size
        }

        override suspend fun release(
            ids: List<String>,
            nextAttemptAt: Long,
        ) {
            ids.forEach { id -> items[id]?.let { items[id] = it.copy(status = OutboxStatus.PENDING, nextAttemptAt = nextAttemptAt) } }
            save()
        }

        override suspend fun markSynced(ids: List<String>) {
            ids.forEach { items.remove(it) }
            save()
        }

        override suspend fun markRetry(
            id: String,
            nextAttemptAt: Long,
        ) {
            items[id]?.let {
                items[id] = it.copy(status = OutboxStatus.PENDING, attempts = it.attempts + 1, nextAttemptAt = nextAttemptAt)
            }
            save()
        }

        override suspend fun markDead(
            id: String,
            reason: String,
        ) {
            items[id]?.let { items[id] = it.copy(status = OutboxStatus.DEAD_LETTER, deadReason = reason) }
            save()
        }

        override suspend fun cancel(id: String) {
            items.remove(id)
            save()
        }

        override suspend fun revive(id: String) {
            items[id]?.let { items[id] = it.copy(status = OutboxStatus.PENDING, attempts = 0, nextAttemptAt = 0L, deadReason = null) }
            save()
        }

        override suspend fun clear() {
            items.clear()
            save()
        }

        override suspend fun pendingCount(lane: OutboxLane): Int = items.values.count { it.lane == lane && it.status == OutboxStatus.PENDING }

        override suspend fun deadLetters(): List<OutboxItem> = items.values.filter { it.status == OutboxStatus.DEAD_LETTER }

        override suspend fun deadLetterCount(): Int = deadLetters().size

        override suspend fun deadLetterPreviews(limit: Int): List<DeadLetterPreview> =
            deadLetters().take(limit).map { DeadLetterPreview(it.id, it.method, it.path, it.attempts, it.deadReason) }

        override suspend fun pendingPreviews(
            pathPrefix: String,
            limit: Int,
            connectionId: String?,
        ): List<PendingPreview> =
            items.values
                .filter {
                    it.status == OutboxStatus.PENDING &&
                        it.path.startsWith(pathPrefix) &&
                        (connectionId == null || it.connectionId == connectionId)
                }.sortedBy { it.createdAt }
                .take(limit)
                .map { PendingPreview(it.id, it.method, it.path, it.createdAt) }

        override suspend fun reviveAll(): Int {
            val dead = deadLetters()
            dead.forEach { items[it.id] = it.copy(status = OutboxStatus.PENDING, attempts = 0, nextAttemptAt = 0L, deadReason = null) }
            if (dead.isNotEmpty()) save()
            return dead.size
        }
    }

    private class CountingSender : SyncSender {
        var calls = 0

        override suspend fun send(
            method: String,
            path: String,
            body: ByteArray,
        ): SendResult {
            calls++
            return SendResult.Success()
        }
    }

    private class Router : ConnectionRouter {
        override fun activeConnectionId(): String = "conn-a"

        override fun setActive(connectionId: String) = Unit
    }

    @Test
    fun `staged LARGE row is sent once and cannot duplicate after reopen`() =
        runTest {
            val file = File.createTempFile("outbox", ".txt")
            try {
                val staging = FakeStaging()
                val repository =
                    DocumentUploadRepository(
                        store = PersistedStore(file),
                        staging = staging,
                        connections = Router(),
                        idGenerator = { "doc-1" },
                        clock = { 7L },
                    )
                repository.upload(
                    bytes = "pdf-bytes".encodeToByteArray(),
                    filename = "letter.pdf",
                    contentType = "application/pdf",
                )
                assertEquals("queued while offline", 1, PersistedStore(file).pendingCount(OutboxLane.LARGE))

                val sender = CountingSender()
                val body = { item: OutboxItem ->
                    item.contentRef?.let(staging.files::get)?.let { LargeDocumentBody.encode(item, it) }
                }

                SyncCoordinator(
                    store = PersistedStore(file),
                    sender = sender,
                    config =
                        SyncCoordinator.Config(
                            largeBody = body,
                            onLargeItemSettled = { item, _ -> item.contentRef?.let(staging::delete) },
                        ),
                ).drain(now = 1_000L)

                assertEquals("exactly one send", 1, sender.calls)
                assertNull("the row is gone after success", PersistedStore(file).get("doc-1"))

                SyncCoordinator(
                    store = PersistedStore(file),
                    sender = sender,
                    config = SyncCoordinator.Config(largeBody = body),
                ).drain(now = 2_000L)

                assertEquals("a reopen + drain does not duplicate the upload", 1, sender.calls)
                assertEquals(0, PersistedStore(file).pendingCount(OutboxLane.LARGE))
            } finally {
                file.delete()
            }
        }
}
