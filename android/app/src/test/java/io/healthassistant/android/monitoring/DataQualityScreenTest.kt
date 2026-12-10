package io.healthassistant.android.monitoring

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.source.HcAvailability
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** W1.5 data-quality gate: each reason renders its own copy, the server
 *  counters are counted (not named/valued), and duplicates are a visible
 *  warning rather than a silent drop. */
@RunWith(RobolectricTestRunner::class)
class DataQualityScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun state(): DataQualityState =
        DataQualityState(
            sources =
                listOf(
                    SourceQuality(
                        sourceId = "health_connect",
                        displayName = "Health Connect",
                        kind = SourceKind.HEALTH_CONNECT,
                        availability = HcAvailability.AVAILABLE,
                        sourceEnabled = true,
                        coverageFromMs = 1_000_000_000_000,
                        coveragePendingFromMs = null,
                        metrics =
                            listOf(
                                MetricQuality(
                                    type = HcType.STEPS,
                                    enabled = true,
                                    totalSynced = 0,
                                    lastSampleAtMs = null,
                                    emptyReason = EmptyReason.PERMISSION_DENIED,
                                    mappingGaps = 0,
                                    rejected = 0,
                                    possibleDuplicates = 0,
                                ),
                                MetricQuality(
                                    type = HcType.POWER,
                                    enabled = true,
                                    totalSynced = 0,
                                    lastSampleAtMs = null,
                                    emptyReason = EmptyReason.SERVER_UNSUPPORTED,
                                    mappingGaps = 2,
                                    rejected = 0,
                                    possibleDuplicates = 0,
                                ),
                                MetricQuality(
                                    type = HcType.HEART_RATE,
                                    enabled = true,
                                    totalSynced = 4,
                                    lastSampleAtMs = 1_000_000_000_000,
                                    emptyReason = null,
                                    mappingGaps = 0,
                                    rejected = 0,
                                    possibleDuplicates = 1,
                                ),
                            ),
                        rejected = 1,
                        mappingGaps = 2,
                        possibleDuplicates = 1,
                        lastSampleAtMs = 1_000_000_000_000,
                    ),
                ),
        )

    @Test
    fun `each empty reason renders its own title`() {
        composeRule.setContent {
            DataQualityScreen(state = state(), onBack = {}, nowMs = 1_000_000_000_000)
        }
        composeRule.onNodeWithText("No permission").assertIsDisplayed()
        composeRule.onNodeWithText("Unsupported by the server").assertIsDisplayed()
        composeRule.onNodeWithTag("data_quality_reason_STEPS").assertIsDisplayed()
        composeRule.onNodeWithTag("data_quality_reason_POWER").assertIsDisplayed()
    }

    @Test
    fun `server counters are shown as counts and duplicates are a warning`() {
        composeRule.setContent {
            DataQualityScreen(state = state(), onBack = {}, nowMs = 1_000_000_000_000)
        }
        composeRule.onNodeWithText("doesn't recognise the metric", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("rejected them during validation", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("may duplicate an existing result", substring = true).assertIsDisplayed()
    }

    @Test
    fun `manual source never shows health connect availability or coverage`() {
        val manual =
            SourceQuality(
                sourceId = "manual",
                displayName = "Manual Entry",
                kind = SourceKind.MANUAL,
                availability = HcAvailability.NO_PROVIDER,
                sourceEnabled = true,
                coverageFromMs = null,
                coveragePendingFromMs = null,
                metrics = emptyList(),
                rejected = 0,
                mappingGaps = 0,
                possibleDuplicates = 0,
                lastSampleAtMs = null,
            )
        composeRule.setContent {
            DataQualityScreen(
                state = DataQualityState(sources = listOf(manual)),
                onBack = {},
                nowMs = 1_000_000_000_000,
            )
        }
        composeRule.onNodeWithText("On this device").assertIsDisplayed()
        composeRule.onNodeWithText("No readings from this source yet.").assertIsDisplayed()
        composeRule.onNodeWithText("Health Connect isn't installed", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("History from", substring = true).assertDoesNotExist()
    }
}
