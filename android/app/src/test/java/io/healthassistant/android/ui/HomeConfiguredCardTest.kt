package io.healthassistant.android.ui

import io.healthassistant.shared.data.BiomarkerOptions
import io.healthassistant.shared.data.BiomarkerReading
import io.healthassistant.shared.data.BiomarkerSummary
import io.healthassistant.shared.data.HomeDashboardBuilder
import io.healthassistant.shared.data.ObservationCode
import io.healthassistant.shared.data.ObservationPoint
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cache-first Home must never drop a card the user configured just because a
 * secondary flow (the catalog) has not emitted. A card with no data yet keeps
 * its slot as a pending skeleton; its data fills in when the flow lands.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeConfiguredCardTest {
    private val weight = "29463-7"
    private val steps = "55423-8"

    private fun summary() = BiomarkerSummary(id = "bio-weight", name = "Weight", code = weight, unit = "kg")

    private fun observation() =
        ObservationPoint(
            id = "obs-weight",
            rawValue = 72.5,
            normalizedUnit = "kg",
            effectiveDatetime = "2026-12-13T10:00:00Z",
            code = ObservationCode(coding = listOf(ObservationCode.Coding(code = weight))),
        )

    @Test
    fun `a configured card stays pending while the catalog is unknown`() {
        val readings = homeReadings(setOf(weight), merged = emptyList(), options = emptyList(), catalogKnown = false)

        val card = readings.single()
        assertEquals(weight, card.code)
        assertEquals("Weight", card.displayName)
        assertTrue("no data yet is not a claim while the catalog is loading", card.pending)
    }

    @Test
    fun `an emitted catalog fills the configured card in`() {
        val catalog = listOf(summary())
        val readings =
            homeReadings(
                shownCodes = setOf(weight),
                merged = HomeDashboardBuilder.fromServer(listOf(observation()), catalog),
                options = BiomarkerOptions.from(catalog, listOf(observation())),
                catalogKnown = true,
            )

        val card = readings.single()
        assertEquals("Weight", card.displayName)
        assertEquals(72.5, card.value)
        assertEquals("kg", card.unit)
        assertFalse(card.pending)
    }

    @Test
    fun `a catalog without the code still keeps the configured card`() {
        val readings = homeReadings(setOf(weight), merged = emptyList(), options = emptyList(), catalogKnown = true)

        val card = readings.single()
        assertEquals(weight, card.code)
        assertFalse("a known catalog means the card really has no data yet", card.pending)
    }

    @Test
    fun `a configured card is present on the first emission and fills in after`() =
        runTest {
            val configured = setOf(weight)
            val catalog = MutableStateFlow<List<BiomarkerSummary>?>(null)
            val observations = MutableStateFlow(emptyList<ObservationPoint>())
            val emissions = mutableListOf<List<BiomarkerReading>>()
            val job =
                launch {
                    combine(catalog, observations) { known, points ->
                        homeReadings(
                            shownCodes = configured,
                            merged = HomeDashboardBuilder.fromServer(points, known.orEmpty()),
                            options = BiomarkerOptions.from(known.orEmpty(), points),
                            catalogKnown = known != null,
                        )
                    }.collect { emissions += it }
                }
            runCurrent()

            assertEquals("the first frame already has the card", 1, emissions.size)
            assertTrue(emissions.single().single().pending)
            assertEquals("Weight", emissions.single().single().displayName)

            catalog.value = listOf(summary())
            observations.value = listOf(observation())
            runCurrent()

            val filled = emissions.last().single()
            assertEquals("Weight", filled.displayName)
            assertEquals(72.5, filled.value)
            assertFalse(filled.pending)
            job.cancel()
        }

    @Test
    fun `an unknown catalog never reports an empty dashboard`() {
        val readings = homeReadings(setOf(weight, steps), merged = emptyList(), options = emptyList(), catalogKnown = false)

        assertEquals(2, readings.size)
        assertTrue(readings.all { it.pending })
        assertEquals(listOf("Weight", "Steps"), readings.map { it.displayName })
    }
}
