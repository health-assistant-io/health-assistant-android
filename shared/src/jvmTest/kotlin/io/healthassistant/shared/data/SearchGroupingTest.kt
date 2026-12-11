package io.healthassistant.shared.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Grouping and the search-run outcomes. Every result carries its source; an
 * unknown type is dropped rather than shown unattributed; a result never
 * carries a URL; and no network is an explicit offline state, not an empty
 * result.
 */
class SearchGroupingTest {
    private class FakeGateway(
        private val result: SearchGatewayResult,
    ) : SearchGateway {
        var calls = 0

        override suspend fun search(
            q: String,
            types: List<String>?,
            limit: Int,
        ): SearchGatewayResult {
            calls += 1
            return result
        }
    }

    private fun hit(
        type: String,
        id: String,
        label: String = id,
    ) = SearchHit(type = type, id = id, label = label, subtitle = "sub", date = "2026-01-01")

    @Test
    fun `hits group by source in the fixed order and nothing is unattributed`() {
        val hits =
            listOf(
                hit("document", "d1", "lab.pdf"),
                hit("observation", "o1", "Ferritin"),
                hit("examination", "e1", "Blood panel"),
                hit("medication", "m1", "Metformin"),
                hit("event", "v1", "Flu"),
                hit("patient", "p1", "Bound"),
                hit("mystery", "x1", "no source"),
                hit("document", "d1", "lab.pdf"),
            )

        val groups = groupSearchHits(hits)

        assertEquals(
            listOf(
                SearchSource.PATIENT,
                SearchSource.EXAMINATION,
                SearchSource.MEDICATION,
                SearchSource.OBSERVATION,
                SearchSource.DOCUMENT,
                SearchSource.EVENT,
            ),
            groups.map { it.source },
        )
        assertTrue(groups.flatMap { it.hits }.none { it.id == "x1" })
        assertEquals("a duplicate is shown once", 1, groups.first { it.source == SearchSource.DOCUMENT }.hits.size)
        assertTrue(groups.all { it.hits.isNotEmpty() })
    }

    @Test
    fun `a numeric value is not a search field - only the hit shape is trusted`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        val decoded =
            json.decodeFromString(
                SearchResponse.serializer(),
                """{"results":[{"type":"document","id":"d1","label":"letter.pdf","subtitle":"processed","date":"2026-01-01","url":"https://evil.example/x","value":42}]}""",
            )
        val hit = decoded.results.single()
        assertEquals("letter.pdf", hit.label)
        assertEquals("processed", hit.subtitle)
        assertEquals("d1", hit.id)
        val reencoded = json.encodeToString(SearchResponse.serializer(), decoded)
        assertFalse("a search result carries no URL", reencoded.contains("evil.example"))
        assertFalse(reencoded.contains("\"url\""))
    }

    @Test
    fun `a search with no network is named offline and never calls the gateway`() =
        runTest {
            val gateway = FakeGateway(SearchGatewayResult.Results(listOf(hit("document", "d1"))))
            val result = SearchRunner(gateway, NetworkStatus { false }).run("letter")
            assertEquals(SearchRunResult.Offline, result)
            assertEquals(0, gateway.calls)
        }

    @Test
    fun `a two-character query is rejected client-side before any request`() =
        runTest {
            val gateway = FakeGateway(SearchGatewayResult.Results(emptyList()))
            assertEquals(SearchRunResult.TooShort, SearchRunner(gateway, NetworkStatus { true }).run("ab"))
            assertEquals(0, gateway.calls)
        }

    @Test
    fun `flag off and a missing document grant are named states`() =
        runTest {
            assertEquals(
                SearchRunResult.FeatureDisabled,
                SearchRunner(FakeGateway(SearchGatewayResult.FeatureDisabled), NetworkStatus { true }).run("letter"),
            )
            assertEquals(
                SearchRunResult.NotPermitted,
                SearchRunner(FakeGateway(SearchGatewayResult.NotPermitted), NetworkStatus { true }).run("letter"),
            )
        }

    @Test
    fun `a successful query returns the hits for grouping`() =
        runTest {
            val hits = listOf(hit("medication", "m1"), hit("document", "d1"))
            val result = SearchRunner(FakeGateway(SearchGatewayResult.Results(hits)), NetworkStatus { true }).run("met")
            assertEquals(SearchRunResult.Results(hits), result)
        }

    @Test
    fun `the surface probe distinguishes off, forbidden, enabled and an old server`() {
        assertEquals(SurfaceAvailability.DISABLED, surfaceAvailability(404, "feature_disabled"))
        assertEquals(SurfaceAvailability.NOT_PERMITTED, surfaceAvailability(403, "forbidden"))
        assertEquals("an enabled route proves itself with a validation error", SurfaceAvailability.ENABLED, surfaceAvailability(422, "validation"))
        assertEquals(SurfaceAvailability.ENABLED, surfaceAvailability(200, null))
        assertEquals("an old server without the route is not 'disabled'", SurfaceAvailability.UNKNOWN, surfaceAvailability(404, "not_found"))
        assertEquals(SurfaceAvailability.UNKNOWN, surfaceAvailability(503, null))
    }
}
