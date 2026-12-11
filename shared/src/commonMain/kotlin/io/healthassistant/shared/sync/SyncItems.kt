package io.healthassistant.shared.sync

import io.healthassistant.bridge.ClientRecord
import io.healthassistant.bridge.SyncPayload
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Convenience builders for outbox items — used by the Health Connect adapter
 *  (Phase 3) and by the dashboard's "Sync now" debug trigger (Phase 5). */
object SyncItems {

    private val json = Json { encodeDefaults = false }

    /** Encode a one-record `/sync` request body (the outbox payload). Also used
     *  by the manual-reading path, which enqueues through [MutationQueue] so the
     *  reading survives a restart. */
    fun recordBody(
        clientVersion: String,
        sourceSystem: String,
        record: ClientRecord,
        cursor: String? = null,
    ): ByteArray {
        val payload = SyncPayload(clientVersion, sourceSystem, cursor, listOf(record))
        return json.encodeToString(SyncPayload.serializer(), payload).encodeToByteArray()
    }

    /** A `/sync` POST item carrying one quantitative record (e.g. an HC reading). */
    @OptIn(ExperimentalUuidApi::class)
    fun recordItem(
        clientVersion: String,
        sourceSystem: String,
        record: ClientRecord,
        cursor: String? = null,
        connectionId: String? = null,
    ): OutboxItem =
        OutboxItem(
            id = Uuid.random().toString(),
            method = "POST",
            path = "/sync",
            payload = recordBody(clientVersion, sourceSystem, record, cursor),
            connectionId = connectionId,
        )

    /** A synthetic Heart Rate reading (for the Phase 5 on-device "Sync now" trigger). */
    fun heartRateItem(
        bpm: Double = 72.0,
        clientVersion: String = "0.1",
        sourceSystem: String = "android-app",
    ): OutboxItem = recordItem(
        clientVersion, sourceSystem,
        ClientRecord(
            type = "quantitative", code = "8867-4", codingSystem = "loinc",
            name = "Heart Rate", value = bpm, unit = "bpm",
            timestamp = Clock.System.now().toString(),
        ),
    )

    private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    /** The record code (LOINC/custom) carried by a `/sync` outbox item's payload,
     *  or null if the item isn't a single-record sync payload. Used by the worker
     *  to tally per-biomarker progress without pulling serialization into `:app`. */
    fun recordCode(item: OutboxItem): String? =
        runCatching {
            JSON.decodeFromString(SyncPayload.serializer(), item.payload.decodeToString())
                .records?.firstOrNull()?.code
        }.getOrNull()
}
