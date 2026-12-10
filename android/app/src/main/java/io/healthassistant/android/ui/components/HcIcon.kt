package io.healthassistant.android.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Height
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.ui.graphics.vector.ImageVector
import io.healthassistant.shared.healthconnect.HcType

/** Semantic icon per [HcType], reused on Home, Insights, and Records. */
fun hcIcon(type: HcType): ImageVector =
    when (type) {
        HcType.HEART_RATE -> Icons.Outlined.Favorite
        HcType.STEPS -> Icons.Outlined.DirectionsWalk
        HcType.WEIGHT -> Icons.Outlined.MonitorWeight
        HcType.OXYGEN_SATURATION -> Icons.Outlined.Air
        HcType.SLEEP_DURATION -> Icons.Outlined.Bedtime
        HcType.BLOOD_PRESSURE_SYS, HcType.BLOOD_PRESSURE_DIA -> Icons.Outlined.MonitorHeart
        HcType.BLOOD_GLUCOSE -> Icons.Outlined.WaterDrop
        HcType.BODY_TEMPERATURE -> Icons.Outlined.Thermostat
        HcType.RESPIRATION_RATE -> Icons.Outlined.Air
        HcType.HEIGHT -> Icons.Outlined.Height
        HcType.DISTANCE -> Icons.Outlined.DirectionsRun
        HcType.CALORIES -> Icons.Outlined.LocalFireDepartment
        HcType.RESTING_HEART_RATE -> Icons.Outlined.Favorite
        HcType.HRV_RMSSD -> Icons.Outlined.MonitorHeart
        HcType.VO2_MAX -> Icons.Outlined.Air
        HcType.SLEEP_STAGE -> Icons.Outlined.Bedtime
        HcType.EXERCISE_SESSION -> Icons.Outlined.DirectionsRun
        HcType.EXERCISE_DURATION -> Icons.Outlined.DirectionsRun
        HcType.EXERCISE_ENERGY -> Icons.Outlined.LocalFireDepartment
        HcType.SPEED -> Icons.Outlined.DirectionsRun
        HcType.POWER -> Icons.Outlined.LocalFireDepartment
        HcType.FLOORS_CLIMBED -> Icons.Outlined.DirectionsWalk
        HcType.WHEELCHAIR_PUSHES -> Icons.Outlined.DirectionsWalk
        HcType.BODY_FAT,
        HcType.LEAN_MASS,
        HcType.BONE_MASS,
        HcType.BASAL_METABOLIC_RATE,
        -> Icons.Outlined.MonitorWeight
        HcType.NUTRITION_ENERGY,
        HcType.NUTRITION_PROTEIN,
        HcType.NUTRITION_CARBS,
        HcType.NUTRITION_FAT,
        -> Icons.Outlined.Science
        HcType.HYDRATION -> Icons.Outlined.WaterDrop
        HcType.MINDFULNESS -> Icons.Outlined.Bedtime
        HcType.MENSTRUAL_FLOW,
        HcType.MENSTRUAL_PERIOD,
        -> Icons.Outlined.Favorite
    }

/** Icon for a Home card: the HC semantic icon when the reading maps to a known
 *  [HcType], else a generic science/lab icon for instance-only biomarkers. */
fun biomarkerIcon(hcType: HcType?): ImageVector = hcType?.let(::hcIcon) ?: Icons.Outlined.Science
