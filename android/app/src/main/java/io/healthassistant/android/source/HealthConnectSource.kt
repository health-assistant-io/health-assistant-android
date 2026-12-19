package io.healthassistant.android.source

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.feature.ExperimentalMindfulnessSessionApi
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.MenstruationFlowRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.WheelchairPushesRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import io.healthassistant.android.settings.HealthConnectPermissions
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.source.DailyAggregation
import io.healthassistant.shared.source.DailyTotal
import io.healthassistant.shared.source.HcAvailability
import io.healthassistant.shared.source.HcAvailabilityProbe
import io.healthassistant.shared.source.HcChangesPage
import io.healthassistant.shared.source.HcCursorState
import io.healthassistant.shared.source.HcInvalidTokenException
import io.healthassistant.shared.source.HcPage
import io.healthassistant.shared.source.HcPermissionException
import io.healthassistant.shared.source.HcReadLoop
import io.healthassistant.shared.source.HcReader
import io.healthassistant.shared.source.HcTransientException
import io.healthassistant.shared.source.HealthDataSource
import io.healthassistant.shared.source.ReadResult
import io.healthassistant.shared.source.isInvalidChangesToken
import io.healthassistant.shared.source.readAllPages
import io.healthassistant.shared.time.Clock
import io.healthassistant.shared.time.SystemClock
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.time.Duration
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

    override suspend fun availability(): HcAvailability =
        try {
            val status = HealthConnectClient.getSdkStatus(context)
            if (status != HEALTH_CONNECT_AVAILABLE) {
                HcAvailabilityProbe.fromStatus(status)
            } else {
                val granted =
                    HealthConnectClient
                        .getOrCreate(context)
                        .permissionController
                        .getGrantedPermissions()
                HcAvailabilityProbe.resolve(
                    status,
                    granted.any { it in HealthConnectPermissions.typeReadPermissions },
                )
            }
        } catch (e: Exception) {
            HcAvailability.NO_PROVIDER
        }

    /** The Android 15 background-read grant, for the sync screen's status card. */
    suspend fun backgroundReadsPermissionGranted(): Boolean =
        runCatching {
            HealthConnectClient
                .getOrCreate(context)
                .permissionController
                .getGrantedPermissions()
                .contains(HealthConnectPermissions.BACKGROUND_READ)
        }.getOrDefault(false)

    suspend fun grantedPermissions(): Set<String> = HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()

    /**
     * Bounded contributor scan for the Connected apps section: one page of
     * each allowed [CONTRIBUTOR_RECORD_TYPES] entry in the recent window.
     * Origins with records are grouped by package name with their record types
     * and newest timestamp. A type the provider refuses (SecurityException,
     * unsupported API) is skipped so the remaining types still report.
     */
    suspend fun contributorActivity(
        sinceMs: Long,
        untilMs: Long,
        allowedTypes: Set<HcType>,
    ): List<HcContributorOrigin> {
        val client = HealthConnectClient.getOrCreate(context)
        val filter =
            TimeRangeFilter.between(
                Instant.ofEpochMilli(sinceMs),
                Instant.ofEpochMilli(untilMs),
            )
        val latest = HashMap<Pair<HcType, String>, Long>()
        for (type in CONTRIBUTOR_RECORD_TYPES) {
            if (type !in allowedTypes) continue
            try {
                val records = readContributorPage(client, recordClassRecord(type), filter)
                for (record in records) {
                    val packageName =
                        record.metadata.dataOrigin.packageName
                            .takeIf { it.isNotBlank() } ?: continue
                    val lastSeenMs = recordSpan(record)?.second?.minus(1L) ?: continue
                    val key = type to packageName
                    val previous = latest[key]
                    if (previous == null || lastSeenMs > previous) latest[key] = lastSeenMs
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
            }
        }
        val activity =
            latest.map { (key, lastSeenMs) ->
                HcContributorActivity(
                    packageName = key.second,
                    type = key.first,
                    lastSeenMs = lastSeenMs,
                )
            }
        return groupContributorActivity(activity)
    }

    @Suppress("UNCHECKED_CAST")
    private fun recordClassRecord(type: HcType): KClass<Record> = recordClass(type) as KClass<Record>

    private suspend fun <T : Record> readContributorPage(
        client: HealthConnectClient,
        recordType: KClass<T>,
        filter: TimeRangeFilter,
    ): List<T> =
        client
            .readRecords(
                ReadRecordsRequest(
                    recordType = recordType,
                    timeRangeFilter = filter,
                    ascendingOrder = false,
                    pageSize = CONTRIBUTOR_PAGE_SIZE,
                ),
            ).records

    override suspend fun read(
        types: Set<HcType>,
        cursors: Map<HcType, HcCursorState>,
    ): ReadResult {
        val client = HealthConnectClient.getOrCreate(context)
        val reader =
            object : HcReader {
                override suspend fun readWindow(
                    type: HcType,
                    sinceMs: Long,
                    untilMs: Long,
                ): List<RawSample> =
                    guarded {
                        readType(client, type, sinceMs, untilMs).also {
                            android.util.Log.i(TAG, "readType $type: ${it.size} samples")
                        }
                    }

                override suspend fun readChanges(
                    type: HcType,
                    token: String,
                ): HcChangesPage =
                    guarded {
                        val response =
                            try {
                                client.getChanges(token)
                            } catch (e: Exception) {
                                if (e.isInvalidChangesToken()) {
                                    throw HcInvalidTokenException(cause = e)
                                }
                                throw e
                            }
                        if (response.changesTokenExpired) throw HcInvalidTokenException()
                        // Ignore deletions; only upserted records carry data we can send.
                        val spans =
                            response.changes.mapNotNull { change ->
                                (change as? UpsertionChange)?.record?.let(::recordSpan)
                            }
                        val samples =
                            if (spans.isEmpty()) {
                                emptyList()
                            } else {
                                readType(client, type, spans.minOf { it.first }, spans.maxOf { it.second })
                            }
                        HcChangesPage(samples, response.nextChangesToken, response.hasMore)
                    }

                override suspend fun initialToken(type: HcType): String =
                    guarded {
                        client.getChangesToken(ChangesTokenRequest(recordTypes = setOf(recordClass(type))))
                    }
            }
        return HcReadLoop(reader, clock).read(types, cursors)
    }

    private suspend fun <T> guarded(block: suspend () -> T): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: HcInvalidTokenException) {
            throw e
        } catch (e: SecurityException) {
            throw HcPermissionException(cause = e)
        } catch (e: IOException) {
            throw HcTransientException(cause = e)
        } catch (e: TimeoutException) {
            throw HcTransientException(cause = e)
        }

    private fun instantSpan(time: Instant): Pair<Long, Long> = time.toEpochMilli() to time.toEpochMilli() + 1L

    private fun intervalSpan(
        start: Instant,
        end: Instant,
    ): Pair<Long, Long> = start.toEpochMilli() to end.toEpochMilli() + 1L

    @OptIn(ExperimentalMindfulnessSessionApi::class)
    private fun recordSpan(record: Record): Pair<Long, Long>? =
        when (record) {
            is HeartRateRecord -> intervalSpan(record.startTime, record.endTime)
            is StepsRecord -> intervalSpan(record.startTime, record.endTime)
            is WeightRecord -> instantSpan(record.time)
            is OxygenSaturationRecord -> instantSpan(record.time)
            is SleepSessionRecord -> intervalSpan(record.startTime, record.endTime)
            is androidx.health.connect.client.records.BloodPressureRecord -> instantSpan(record.time)
            is androidx.health.connect.client.records.BloodGlucoseRecord -> instantSpan(record.time)
            is androidx.health.connect.client.records.BodyTemperatureRecord -> instantSpan(record.time)
            is androidx.health.connect.client.records.RespiratoryRateRecord -> instantSpan(record.time)
            is androidx.health.connect.client.records.HeightRecord -> instantSpan(record.time)
            is androidx.health.connect.client.records.DistanceRecord -> intervalSpan(record.startTime, record.endTime)
            is androidx.health.connect.client.records.TotalCaloriesBurnedRecord -> intervalSpan(record.startTime, record.endTime)
            is RestingHeartRateRecord -> instantSpan(record.time)
            is HeartRateVariabilityRmssdRecord -> instantSpan(record.time)
            is Vo2MaxRecord -> instantSpan(record.time)
            is ExerciseSessionRecord -> intervalSpan(record.startTime, record.endTime)
            is ActiveCaloriesBurnedRecord -> intervalSpan(record.startTime, record.endTime)
            is SpeedRecord -> intervalSpan(record.startTime, record.endTime)
            is PowerRecord -> intervalSpan(record.startTime, record.endTime)
            is FloorsClimbedRecord -> intervalSpan(record.startTime, record.endTime)
            is WheelchairPushesRecord -> intervalSpan(record.startTime, record.endTime)
            is BodyFatRecord -> instantSpan(record.time)
            is LeanBodyMassRecord -> instantSpan(record.time)
            is BoneMassRecord -> instantSpan(record.time)
            is BasalMetabolicRateRecord -> instantSpan(record.time)
            is NutritionRecord -> intervalSpan(record.startTime, record.endTime)
            is HydrationRecord -> intervalSpan(record.startTime, record.endTime)
            is MindfulnessSessionRecord -> intervalSpan(record.startTime, record.endTime)
            is MenstruationFlowRecord -> instantSpan(record.time)
            is MenstruationPeriodRecord -> intervalSpan(record.startTime, record.endTime)
            else -> null
        }

    @OptIn(ExperimentalMindfulnessSessionApi::class)
    private fun recordClass(type: HcType): KClass<out Record> =
        when (type) {
            HcType.HEART_RATE -> HeartRateRecord::class
            HcType.STEPS -> StepsRecord::class
            HcType.WEIGHT -> WeightRecord::class
            HcType.OXYGEN_SATURATION -> OxygenSaturationRecord::class
            HcType.SLEEP_DURATION, HcType.SLEEP_STAGE -> SleepSessionRecord::class
            HcType.BLOOD_PRESSURE_SYS, HcType.BLOOD_PRESSURE_DIA ->
                androidx.health.connect.client.records.BloodPressureRecord::class
            HcType.BLOOD_GLUCOSE -> androidx.health.connect.client.records.BloodGlucoseRecord::class
            HcType.BODY_TEMPERATURE -> androidx.health.connect.client.records.BodyTemperatureRecord::class
            HcType.RESPIRATION_RATE -> androidx.health.connect.client.records.RespiratoryRateRecord::class
            HcType.HEIGHT -> androidx.health.connect.client.records.HeightRecord::class
            HcType.DISTANCE -> androidx.health.connect.client.records.DistanceRecord::class
            HcType.CALORIES -> androidx.health.connect.client.records.TotalCaloriesBurnedRecord::class
            HcType.RESTING_HEART_RATE -> RestingHeartRateRecord::class
            HcType.HRV_RMSSD -> HeartRateVariabilityRmssdRecord::class
            HcType.VO2_MAX -> Vo2MaxRecord::class
            HcType.EXERCISE_SESSION, HcType.EXERCISE_DURATION -> ExerciseSessionRecord::class
            HcType.EXERCISE_ENERGY -> ActiveCaloriesBurnedRecord::class
            HcType.SPEED -> SpeedRecord::class
            HcType.POWER -> PowerRecord::class
            HcType.FLOORS_CLIMBED -> FloorsClimbedRecord::class
            HcType.WHEELCHAIR_PUSHES -> WheelchairPushesRecord::class
            HcType.BODY_FAT -> BodyFatRecord::class
            HcType.LEAN_MASS -> LeanBodyMassRecord::class
            HcType.BONE_MASS -> BoneMassRecord::class
            HcType.BASAL_METABOLIC_RATE -> BasalMetabolicRateRecord::class
            HcType.NUTRITION_ENERGY, HcType.NUTRITION_PROTEIN, HcType.NUTRITION_CARBS, HcType.NUTRITION_FAT ->
                NutritionRecord::class
            HcType.HYDRATION -> HydrationRecord::class
            HcType.MINDFULNESS -> MindfulnessSessionRecord::class
            HcType.MENSTRUAL_FLOW -> MenstruationFlowRecord::class
            HcType.MENSTRUAL_PERIOD -> MenstruationPeriodRecord::class
        }

    /**
     * Reads every page of [recordType] in [filter]. A bounded read that keeps
     * only the first page silently truncates a wide window while its cursor
     * still advances, so [readAllPages] follows `pageToken` to the end and
     * throws [io.healthassistant.shared.source.HcPageLimitException] rather
     * than returning a partial set.
     */
    private suspend fun <T : Record> readAllRecords(
        client: HealthConnectClient,
        recordType: KClass<T>,
        filter: TimeRangeFilter,
    ): List<T> =
        readAllPages(MAX_READ_PAGES) { pageToken ->
            val response =
                client.readRecords(
                    ReadRecordsRequest(
                        recordType = recordType,
                        timeRangeFilter = filter,
                        pageToken = pageToken,
                    ),
                )
            HcPage(response.records, response.pageToken)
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
            // W1.1 — the canonical Health Connect type map:
            HcType.RESTING_HEART_RATE -> readRestingHeartRate(client, type, filter)
            HcType.HRV_RMSSD -> readHrv(client, type, filter)
            HcType.VO2_MAX -> readVo2Max(client, type, filter)
            HcType.SLEEP_STAGE -> readSleepStages(client, type, filter)
            HcType.EXERCISE_SESSION -> readExerciseSession(client, type, filter)
            HcType.EXERCISE_DURATION -> readExerciseDuration(client, type, filter)
            HcType.EXERCISE_ENERGY -> readExerciseEnergy(client, type, filter)
            HcType.SPEED -> readSpeed(client, type, filter)
            HcType.POWER -> readPower(client, type, filter)
            HcType.FLOORS_CLIMBED -> readFloors(client, type, filter)
            HcType.WHEELCHAIR_PUSHES -> readWheelchairPushes(client, type, filter)
            HcType.BODY_FAT -> readBodyFat(client, type, filter)
            HcType.LEAN_MASS -> readLeanMass(client, type, filter)
            HcType.BONE_MASS -> readBoneMass(client, type, filter)
            HcType.BASAL_METABOLIC_RATE -> readBasalMetabolicRate(client, type, filter)
            HcType.NUTRITION_ENERGY -> readNutrition(client, type, filter, NutritionField.ENERGY)
            HcType.NUTRITION_PROTEIN -> readNutrition(client, type, filter, NutritionField.PROTEIN)
            HcType.NUTRITION_CARBS -> readNutrition(client, type, filter, NutritionField.CARBS)
            HcType.NUTRITION_FAT -> readNutrition(client, type, filter, NutritionField.FAT)
            HcType.HYDRATION -> readHydration(client, type, filter)
            HcType.MINDFULNESS -> readMindfulness(client, type, filter)
            HcType.MENSTRUAL_FLOW -> readMenstrualFlow(client, type, filter)
            HcType.MENSTRUAL_PERIOD -> readMenstrualPeriod(client, type, filter)
        }
    }

    private suspend fun readHeartRate(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val records = readAllRecords(client, HeartRateRecord::class, filter)
        return records.flatMap { record ->
            record.samples.map { sample ->
                RawSample(
                    hcType = type,
                    value = sample.beatsPerMinute.toDouble(),
                    unit = "bpm",
                    timestamp = sample.time.toString(),
                    recordId = record.metadata.recordId(),
                    source = record.metadata.sourcePackage(),
                    rowTime = sample.time.toString(),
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
        val records = readAllRecords(client, WeightRecord::class, filter)
        return records.map { record ->
            RawSample(
                hcType = type,
                value = record.weight.inKilograms,
                unit = "kg",
                timestamp = record.time.toString(),
                recordId = record.metadata.recordId(),
                source = record.metadata.sourcePackage(),
                rowTime = record.time.toString(),
            )
        }
    }

    private suspend fun readOxygenSaturation(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val records = readAllRecords(client, OxygenSaturationRecord::class, filter)
        return records.map { record ->
            RawSample(
                hcType = type,
                value = record.percentage.value,
                unit = "%",
                timestamp = record.time.toString(),
                recordId = record.metadata.recordId(),
                source = record.metadata.sourcePackage(),
                rowTime = record.time.toString(),
            )
        }
    }

    private suspend fun readSleep(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val records = readAllRecords(client, SleepSessionRecord::class, filter)
        return records.map { record ->
            RawSample(
                hcType = type,
                value = Duration.between(record.startTime, record.endTime).toMinutes().toDouble(),
                unit = "min",
                timestamp = record.endTime.toString(),
                recordId = record.metadata.recordId(),
                source = record.metadata.sourcePackage(),
                rowTime = record.startTime.toString(),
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
        val records =
            readAllRecords(
                client,
                androidx.health.connect.client.records.BloodPressureRecord::class,
                filter,
            )
        val sys =
            records.map { record ->
                RawSample(
                    hcType = HcType.BLOOD_PRESSURE_SYS,
                    value = record.systolic.inMillimetersOfMercury,
                    unit = "mmHg",
                    timestamp = record.time.toString(),
                    recordId = record.metadata.recordId(),
                    source = record.metadata.sourcePackage(),
                    rowTime = record.time.toString(),
                )
            }
        val dia =
            records.map { record ->
                RawSample(
                    hcType = HcType.BLOOD_PRESSURE_DIA,
                    value = record.diastolic.inMillimetersOfMercury,
                    unit = "mmHg",
                    timestamp = record.time.toString(),
                    recordId = record.metadata.recordId(),
                    source = record.metadata.sourcePackage(),
                    rowTime = record.time.toString(),
                )
            }
        return sys to dia
    }

    private suspend fun readBloodGlucose(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val records =
            readAllRecords(
                client,
                androidx.health.connect.client.records.BloodGlucoseRecord::class,
                filter,
            )
        return records.map { record ->
            RawSample(
                hcType = type,
                value = record.level.inMillimolesPerLiter,
                unit = "mmol/L",
                timestamp = record.time.toString(),
                recordId = record.metadata.recordId(),
                source = record.metadata.sourcePackage(),
                rowTime = record.time.toString(),
            )
        }
    }

    private suspend fun readBodyTemperature(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val records =
            readAllRecords(
                client,
                androidx.health.connect.client.records.BodyTemperatureRecord::class,
                filter,
            )
        return records.map { record ->
            RawSample(
                hcType = type,
                value = record.temperature.inCelsius,
                unit = "°C",
                timestamp = record.time.toString(),
                recordId = record.metadata.recordId(),
                source = record.metadata.sourcePackage(),
                rowTime = record.time.toString(),
            )
        }
    }

    private suspend fun readRespirationRate(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val records =
            readAllRecords(
                client,
                androidx.health.connect.client.records.RespiratoryRateRecord::class,
                filter,
            )
        return records.map { record ->
            RawSample(
                hcType = type,
                value = record.rate,
                unit = "{breaths}/min",
                timestamp = record.time.toString(),
                recordId = record.metadata.recordId(),
                source = record.metadata.sourcePackage(),
                rowTime = record.time.toString(),
            )
        }
    }

    private suspend fun readHeight(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> {
        val records =
            readAllRecords(
                client,
                androidx.health.connect.client.records.HeightRecord::class,
                filter,
            )
        return records.map { record ->
            RawSample(
                hcType = type,
                value = record.height.inMeters,
                unit = "m",
                timestamp = record.time.toString(),
                recordId = record.metadata.recordId(),
                source = record.metadata.sourcePackage(),
                rowTime = record.time.toString(),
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

    // --- W1.1: the canonical type map -------------------------------------

    private suspend fun readRestingHeartRate(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, RestingHeartRateRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = record.beatsPerMinute.toDouble(),
                    unit = "bpm",
                    timestamp = record.time.toString(),
                    rowTime = record.time.toString(),
                )
            }

    private suspend fun readHrv(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, HeartRateVariabilityRmssdRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = record.heartRateVariabilityMillis,
                    unit = "ms",
                    timestamp = record.time.toString(),
                    rowTime = record.time.toString(),
                )
            }

    private suspend fun readVo2Max(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, Vo2MaxRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = record.vo2MillilitersPerMinuteKilogram,
                    unit = "mL/min/kg",
                    timestamp = record.time.toString(),
                    rowTime = record.time.toString(),
                )
            }

    private suspend fun readSleepStages(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, SleepSessionRecord::class, filter)
            .flatMap { record ->
                record.stages.mapNotNull { stage ->
                    val code = sleepStageCode(stage.stage) ?: return@mapNotNull null
                    RawSample(
                        hcType = type,
                        valueString = code,
                        timestamp = stage.startTime.toString(),
                        recordId = record.metadata.recordId(),
                        source = record.metadata.sourcePackage(),
                        rowTime = stage.startTime.toString(),
                    )
                }
            }

    private suspend fun readExerciseSession(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, ExerciseSessionRecord::class, filter)
            .map { record ->
                RawSample(
                    hcType = type,
                    valueString = exerciseCode(record.exerciseType),
                    timestamp = record.startTime.toString(),
                    recordId = record.metadata.recordId(),
                    source = record.metadata.sourcePackage(),
                    rowTime = record.startTime.toString(),
                )
            }

    private suspend fun readExerciseDuration(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, ExerciseSessionRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = Duration.between(record.startTime, record.endTime).toMinutes().toDouble(),
                    unit = "min",
                    timestamp = record.startTime.toString(),
                    rowTime = record.startTime.toString(),
                )
            }

    private suspend fun readExerciseEnergy(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, ActiveCaloriesBurnedRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = record.energy.inKilocalories,
                    unit = "kcal",
                    timestamp = record.startTime.toString(),
                    rowTime = record.startTime.toString(),
                )
            }

    private suspend fun readSpeed(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, SpeedRecord::class, filter)
            .flatMap { record ->
                record.samples.map { sample ->
                    RawSample(
                        hcType = type,
                        value = sample.speed.inMetersPerSecond,
                        unit = "m/s",
                        timestamp = sample.time.toString(),
                        recordId = record.metadata.recordId(),
                        source = record.metadata.sourcePackage(),
                        rowTime = sample.time.toString(),
                    )
                }
            }

    private suspend fun readPower(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, PowerRecord::class, filter)
            .flatMap { record ->
                record.samples.map { sample ->
                    RawSample(
                        hcType = type,
                        value = sample.power.inWatts,
                        unit = "W",
                        timestamp = sample.time.toString(),
                        recordId = record.metadata.recordId(),
                        source = record.metadata.sourcePackage(),
                        rowTime = sample.time.toString(),
                    )
                }
            }

    private suspend fun readFloors(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, FloorsClimbedRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = record.floors,
                    unit = "count",
                    timestamp = record.startTime.toString(),
                    rowTime = record.startTime.toString(),
                )
            }

    private suspend fun readWheelchairPushes(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, WheelchairPushesRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = record.count.toDouble(),
                    unit = "count",
                    timestamp = record.startTime.toString(),
                    rowTime = record.startTime.toString(),
                )
            }

    private suspend fun readBodyFat(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, BodyFatRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = record.percentage.value,
                    unit = "%",
                    timestamp = record.time.toString(),
                    rowTime = record.time.toString(),
                )
            }

    private suspend fun readLeanMass(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, LeanBodyMassRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = record.mass.inKilograms,
                    unit = "kg",
                    timestamp = record.time.toString(),
                    rowTime = record.time.toString(),
                )
            }

    private suspend fun readBoneMass(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, BoneMassRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = record.mass.inKilograms,
                    unit = "kg",
                    timestamp = record.time.toString(),
                    rowTime = record.time.toString(),
                )
            }

    private suspend fun readBasalMetabolicRate(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, BasalMetabolicRateRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = record.basalMetabolicRate.inKilocaloriesPerDay,
                    unit = "kcal/day",
                    timestamp = record.time.toString(),
                    rowTime = record.time.toString(),
                )
            }

    private suspend fun readNutrition(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
        field: NutritionField,
    ): List<RawSample> =
        readAllRecords(client, NutritionRecord::class, filter)
            .mapNotNull { record ->
                val value =
                    when (field) {
                        NutritionField.ENERGY -> record.energy?.inKilocalories
                        NutritionField.PROTEIN -> record.protein?.inGrams
                        NutritionField.CARBS -> record.totalCarbohydrate?.inGrams
                        NutritionField.FAT -> record.totalFat?.inGrams
                    } ?: return@mapNotNull null
                record.sample(
                    type = type,
                    value = value,
                    unit = field.unit,
                    timestamp = record.startTime.toString(),
                    rowTime = record.startTime.toString(),
                )
            }

    private suspend fun readHydration(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, HydrationRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = record.volume.inLiters,
                    unit = "L",
                    timestamp = record.startTime.toString(),
                    rowTime = record.startTime.toString(),
                )
            }

    @OptIn(ExperimentalMindfulnessSessionApi::class)
    private suspend fun readMindfulness(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, MindfulnessSessionRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = Duration.between(record.startTime, record.endTime).toMinutes().toDouble(),
                    unit = "min",
                    timestamp = record.startTime.toString(),
                    rowTime = record.startTime.toString(),
                )
            }

    private suspend fun readMenstrualFlow(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, MenstruationFlowRecord::class, filter)
            .mapNotNull { record ->
                val code = flowCode(record.flow) ?: return@mapNotNull null
                RawSample(
                    hcType = type,
                    valueString = code,
                    timestamp = record.time.toString(),
                    recordId = record.metadata.recordId(),
                    source = record.metadata.sourcePackage(),
                    rowTime = record.time.toString(),
                )
            }

    private suspend fun readMenstrualPeriod(
        client: HealthConnectClient,
        type: HcType,
        filter: TimeRangeFilter,
    ): List<RawSample> =
        readAllRecords(client, MenstruationPeriodRecord::class, filter)
            .map { record ->
                record.sample(
                    type = type,
                    value = Duration.between(record.startTime, record.endTime).toMinutes() / MINUTES_PER_DAY,
                    unit = "d",
                    timestamp = record.startTime.toString(),
                    rowTime = record.startTime.toString(),
                )
            }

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
            readAllRecords(client, recordType, filter)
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

    private fun androidx.health.connect.client.records.metadata.Metadata.recordId(): String? = id.takeIf { it.isNotBlank() }

    private fun androidx.health.connect.client.records.metadata.Metadata.sourcePackage(): String? = dataOrigin.packageName

    private fun <T : Record> T.sample(
        type: HcType,
        value: Double,
        unit: String,
        timestamp: String,
        rowTime: String,
    ): RawSample =
        RawSample(
            hcType = type,
            value = value,
            unit = unit,
            timestamp = timestamp,
            recordId = metadata.recordId(),
            source = metadata.sourcePackage(),
            rowTime = rowTime,
        )

    private enum class NutritionField(
        val unit: String,
    ) {
        ENERGY("kcal"),
        PROTEIN("g"),
        CARBS("g"),
        FAT("g"),
    }

    private fun sleepStageCode(stage: Int): String? =
        when (stage) {
            SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED -> "AWAKE"
            SleepSessionRecord.STAGE_TYPE_LIGHT -> "LIGHT"
            SleepSessionRecord.STAGE_TYPE_DEEP -> "DEEP"
            SleepSessionRecord.STAGE_TYPE_REM -> "REM"
            else -> null
        }

    private fun flowCode(flow: Int): String? =
        when (flow) {
            MenstruationFlowRecord.FLOW_LIGHT -> "FLOW_LIGHT"
            MenstruationFlowRecord.FLOW_MEDIUM -> "FLOW_MEDIUM"
            MenstruationFlowRecord.FLOW_HEAVY -> "FLOW_HEAVY"
            else -> null
        }

    private fun exerciseCode(exerciseType: Int): String =
        when (exerciseType) {
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "EXERCISE_WALKING"
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
            -> "EXERCISE_RUNNING"
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
            -> "EXERCISE_CYCLING"
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER,
            -> "EXERCISE_SWIMMING"
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
            -> "EXERCISE_STRENGTH_TRAINING"
            ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "EXERCISE_YOGA"
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "EXERCISE_HIKING"
            ExerciseSessionRecord.EXERCISE_TYPE_DANCING -> "EXERCISE_DANCING"
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING,
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE,
            -> "EXERCISE_ROWING"
            ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "EXERCISE_ELLIPTICAL"
            else -> "EXERCISE_OTHER"
        }

    private companion object {
        const val TAG = "HAHealthSource"
        const val HEALTH_CONNECT_AVAILABLE = 3
        const val MINUTES_PER_DAY = 24.0 * 60.0

        /** 10 × the default 1,000-record page; a hard stop against a bad token. */
        const val MAX_READ_PAGES = 10
    }
}
