package io.healthassistant.android.source

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.source.DailyAggregation
import io.healthassistant.shared.source.DailyTotal
import io.healthassistant.shared.source.HcPermissionException
import io.healthassistant.shared.source.HcReadLoop
import io.healthassistant.shared.source.HcReader
import io.healthassistant.shared.source.HcTransientException
import io.healthassistant.shared.source.HealthDataSource
import io.healthassistant.shared.source.ReadResult
import io.healthassistant.shared.time.Clock
import io.healthassistant.shared.time.SystemClock
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeoutException
import kotlin.reflect.KClass

/**
 * Health Connect source adapter (Phase A of the health-connect-sync plan). Reads
 * real on-device health data via [androidx.health.connect:connect-client],
 * converts to [RawSample]s for the existing pure-Kotlin mapper. Permissions are
 * declared in the manifest and requested at runtime from the Settings UI.
 */
class HealthConnectSource(
    private val context: Context,
) : HealthDataSource {
    override val id = "health_connect"
    override val displayName = "Health Connect"
    override val availableTypes = HcType.entries.toList()
    override val clock: Clock = SystemClock

    override suspend fun isAvailable(): Boolean =
        try {
            HealthConnectClient.getSdkStatus(context) == HEALTH_CONNECT_AVAILABLE
        } catch (e: Exception) {
            false
        }

    override suspend fun read(
        types: Set<HcType>,
        since: Map<HcType, Long>,
    ): ReadResult {
        val client = HealthConnectClient.getOrCreate(context)
        val reader =
            HcReader { type, sinceMs, untilMs ->
                try {
                    readType(client, type, sinceMs, untilMs).also {
                        android.util.Log.i(TAG, "readType $type: ${it.size} samples")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SecurityException) {
                    throw HcPermissionException(cause = e)
                } catch (e: IOException) {
                    throw HcTransientException(cause = e)
                } catch (e: TimeoutException) {
                    throw HcTransientException(cause = e)
                }
            }
        return HcReadLoop(reader, clock).read(types, since)
    }

    private suspend fun readType(
        client: HealthConnectClient,
        type: HcType,
        sinceMs: Long,
        untilMs: Long,
    ): List<RawSample> {
        val filter =
            TimeRangeFilter.between(
                Instant.ofEpochMilli(sinceMs),
                Instant.ofEpochMilli(untilMs),
            )
        return when (type) {
            HcType.HEART_RATE -> readHeartRate(client, type, filter)
            HcType.STEPS -> readSteps(client, type, sinceMs, untilMs)
            HcType.WEIGHT -> readWeight(client, type, filter)
            HcType.OXYGEN_SATURATION -> readOxygenSaturation(client, type, filter)
            HcType.SLEEP_DURATION -> readSleep(client, type, filter)
            // Phase J — expanded types:
            HcType.BLOOD_PRESSURE_SYS -> readBloodPressure(client, type, filter).first
            HcType.BLOOD_PRESSURE_DIA -> readBloodPressure(client, type, filter).second
            HcType.BLOOD_GLUCOSE -> readBloodGlucose(client, type, filter)
            HcType.BODY_TEMPERATURE -> readBodyTemperature(client, type, filter)
            HcType.RESPIRATION_RATE -> readRespirationRate(client, type, filter)
            HcType.HEIGHT -> readHeight(client, type, filter)
            HcType.DISTANCE -> readDistance(client, type, sinceMs, untilMs)
            HcType.CALORIES -> readCalories(client, type, sinceMs, untilMs)
        }
    }

    private suspend fun readHeartRate(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val response = client.readRecords(ReadRecordsRequest(HeartRateRecord::class, filter))
        return response.records.flatMap { record ->
            record.samples.map { sample ->
                RawSample(
                    hcType = type,
                    value = sample.beatsPerMinute.toDouble(),
                    unit = "bpm",
                    timestamp = sample.time.toString(),
                )
            }
        }
    }

    private suspend fun readSteps(
        client: HealthConnectClient,
        type: HcType,
        sinceMs: Long,
        untilMs: Long,
    ): List<RawSample> =
        DailyAggregation.toSamples(
            aggregatePerSource(
                client = client,
                recordType = StepsRecord::class,
                metric = StepsRecord.COUNT_TOTAL,
                hcType = type,
                unit = "count",
                sinceMs = sinceMs,
                untilMs = untilMs,
                toDouble = { it.toDouble() },
            ),
            zoneOffsetMs(untilMs),
        )

    private suspend fun readWeight(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val response = client.readRecords(ReadRecordsRequest(WeightRecord::class, filter))
        return response.records.map { record ->
            RawSample(
                hcType = type,
                value = record.weight.inKilograms,
                unit = "kg",
                timestamp = record.time.toString(),
            )
        }
    }

    private suspend fun readOxygenSaturation(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val response = client.readRecords(ReadRecordsRequest(OxygenSaturationRecord::class, filter))
        return response.records.map { record ->
            RawSample(
                hcType = type,
                value = record.percentage.value,
                unit = "%",
                timestamp = record.time.toString(),
            )
        }
    }

    private suspend fun readSleep(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val response = client.readRecords(ReadRecordsRequest(SleepSessionRecord::class, filter))
        return response.records.map { record ->
            val durationMin =
                java.time.Duration
                    .between(record.startTime, record.endTime)
                    .toMinutes()
                    .toDouble()
            RawSample(
                hcType = type,
                value = durationMin,
                unit = "min",
                timestamp = record.endTime.toString(),
            )
        }
    }

    // --- Phase J: expanded Health Connect types ---------------------------

    /** Reads BloodPressureRecord ONCE and returns (systolic, diastolic)
     *  sample lists. The caller picks the half it needs based on [HcType]. */
    private suspend fun readBloodPressure(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): Pair<List<RawSample>, List<RawSample>> {
        val response =
            client.readRecords(
                ReadRecordsRequest(
                    androidx.health.connect.client.records.BloodPressureRecord::class,
                    filter,
                ),
            )
        val sys =
            response.records.map { record ->
                RawSample(
                    hcType = HcType.BLOOD_PRESSURE_SYS,
                    value = record.systolic.inMillimetersOfMercury,
                    unit = "mmHg",
                    timestamp = record.time.toString(),
                )
            }
        val dia =
            response.records.map { record ->
                RawSample(
                    hcType = HcType.BLOOD_PRESSURE_DIA,
                    value = record.diastolic.inMillimetersOfMercury,
                    unit = "mmHg",
                    timestamp = record.time.toString(),
                )
            }
        return sys to dia
    }

    private suspend fun readBloodGlucose(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val response =
            client.readRecords(
                ReadRecordsRequest(
                    androidx.health.connect.client.records.BloodGlucoseRecord::class,
                    filter,
                ),
            )
        return response.records.map { record ->
            RawSample(
                hcType = type,
                value = record.level.inMillimolesPerLiter,
                unit = "mmol/L",
                timestamp = record.time.toString(),
            )
        }
    }

    private suspend fun readBodyTemperature(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val response =
            client.readRecords(
                ReadRecordsRequest(
                    androidx.health.connect.client.records.BodyTemperatureRecord::class,
                    filter,
                ),
            )
        return response.records.map { record ->
            RawSample(
                hcType = type,
                value = record.temperature.inCelsius,
                unit = "°C",
                timestamp = record.time.toString(),
            )
        }
    }

    private suspend fun readRespirationRate(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val response =
            client.readRecords(
                ReadRecordsRequest(
                    androidx.health.connect.client.records.RespiratoryRateRecord::class,
                    filter,
                ),
            )
        return response.records.map { record ->
            RawSample(
                hcType = type,
                value = record.rate,
                unit = "{breaths}/min",
                timestamp = record.time.toString(),
            )
        }
    }

    private suspend fun readHeight(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val response =
            client.readRecords(
                ReadRecordsRequest(
                    androidx.health.connect.client.records.HeightRecord::class,
                    filter,
                ),
            )
        return response.records.map { record ->
            RawSample(
                hcType = type,
                value = record.height.inMeters,
                unit = "m",
                timestamp = record.time.toString(),
            )
        }
    }

    private suspend fun readDistance(
        client: HealthConnectClient,
        type: HcType,
        sinceMs: Long,
        untilMs: Long,
    ): List<RawSample> =
        DailyAggregation.toSamples(
            aggregatePerSource(
                client = client,
                recordType =
                    androidx.health.connect.client.records.DistanceRecord::class,
                metric =
                    androidx.health.connect.client.records.DistanceRecord.DISTANCE_TOTAL,
                hcType = type,
                unit = "m",
                sinceMs = sinceMs,
                untilMs = untilMs,
                toDouble = { it.inMeters },
            ),
            zoneOffsetMs(untilMs),
        )

    private suspend fun readCalories(
        client: HealthConnectClient,
        type: HcType,
        sinceMs: Long,
        untilMs: Long,
    ): List<RawSample> =
        DailyAggregation.toSamples(
            aggregatePerSource(
                client = client,
                recordType =
                    androidx.health.connect.client.records.TotalCaloriesBurnedRecord::class,
                metric =
                    androidx.health.connect.client.records.TotalCaloriesBurnedRecord.ENERGY_TOTAL,
                hcType = type,
                unit = "kcal",
                sinceMs = sinceMs,
                untilMs = untilMs,
                toDouble = { it.inKilocalories },
            ),
            zoneOffsetMs(untilMs),
        )

    /**
     * Aggregates [metric] per data origin over the read window. Health Connect
     * does not group a single aggregate call by origin, so each origin is
     * queried separately; [DailyAggregation] then de-duplicates the day instead
     * of summing origins. The per-origin totals stay available in
     * [DailyAggregation.resolve] for a future data-quality view; [RawSample] and
     * the bridge wire model carry no source field yet, so it is not pushed.
     */
    private suspend fun <T : Record, V : Any> aggregatePerSource(
        client: HealthConnectClient,
        recordType: KClass<T>,
        metric: AggregateMetric<V>,
        hcType: HcType,
        unit: String,
        sinceMs: Long,
        untilMs: Long,
        toDouble: (V) -> Double,
    ): List<DailyTotal> {
        val filter =
            TimeRangeFilter.between(
                Instant.ofEpochMilli(sinceMs),
                Instant.ofEpochMilli(untilMs),
            )
        val origins =
            client
                .readRecords(ReadRecordsRequest(recordType, filter))
                .records
                .mapNotNull { it.metadata.dataOrigin }
                .distinct()
        return origins.mapNotNull { origin ->
            val total =
                client
                    .aggregate(
                        AggregateRequest(
                            metrics = setOf(metric),
                            timeRangeFilter = filter,
                            dataOriginFilter = setOf(origin),
                        ),
                    )[metric]
            total?.let {
                DailyTotal(
                    hcType = hcType,
                    value = toDouble(it),
                    unit = unit,
                    startMs = sinceMs,
                    endMs = untilMs,
                    source = origin.packageName,
                )
            }
        }
    }

    private fun zoneOffsetMs(atMs: Long): Long =
        ZoneId
            .systemDefault()
            .rules
            .getOffset(Instant.ofEpochMilli(atMs))
            .totalSeconds * 1_000L

    private companion object {
        const val TAG = "HAHealthSource"
        const val HEALTH_CONNECT_AVAILABLE = 3
    }
}
