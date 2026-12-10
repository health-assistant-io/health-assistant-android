package io.healthassistant.android.source

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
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
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import io.healthassistant.android.settings.HealthConnectPermissions
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.source.DailyAggregation
import io.healthassistant.shared.source.DailyTotal
import io.healthassistant.shared.source.HcAvailability
import io.healthassistant.shared.source.HcAvailabilityProbe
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
                val readPermissions = HealthConnectPermissions.allReadPermissions - HealthConnectPermissions.HISTORY
                HcAvailabilityProbe.resolve(status, granted.any { it in readPermissions })
            }
        } catch (e: Exception) {
            HcAvailability.NO_PROVIDER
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
        val response = client.readRecords(ReadRecordsRequest(HeartRateRecord::class, filter))
        return response.records.flatMap { record ->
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
        val response = client.readRecords(ReadRecordsRequest(WeightRecord::class, filter))
        return response.records.map { record ->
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
        val response = client.readRecords(ReadRecordsRequest(OxygenSaturationRecord::class, filter))
        return response.records.map { record ->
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
        val response = client.readRecords(ReadRecordsRequest(SleepSessionRecord::class, filter))
        return response.records.map { record ->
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
                    recordId = record.metadata.recordId(),
                    source = record.metadata.sourcePackage(),
                    rowTime = record.time.toString(),
                )
            }
        val dia =
            response.records.map { record ->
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
        client
            .readRecords(ReadRecordsRequest(RestingHeartRateRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(HeartRateVariabilityRmssdRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(Vo2MaxRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(SleepSessionRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(ActiveCaloriesBurnedRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(SpeedRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(PowerRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(FloorsClimbedRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(WheelchairPushesRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(BodyFatRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(LeanBodyMassRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(BoneMassRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(BasalMetabolicRateRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(NutritionRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(HydrationRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(MindfulnessSessionRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(MenstruationFlowRecord::class, filter))
            .records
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
        client
            .readRecords(ReadRecordsRequest(MenstruationPeriodRecord::class, filter))
            .records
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
    }
}
